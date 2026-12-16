package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureSafeText;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionConfigCoordinateProjection;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionResourceLocationProjection;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSnapshotMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedConfigVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourceVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 连接→资源 / 连接→配置 反查的<b>读侧</b>（2026-11-22 波14 P0-1 / P0-2）。
 *
 * <p>判据与资源→连接反查
 * （{@code InfrastructureResourceLocatorServiceImpl.relatedConnections}:1841 →
 * {@code snapshotMapper.selectPublishedConnectionsBySourceKeys}）互为镜像：
 * <b>同源坐标 join（source_key=dataId）</b>，不是内容级引用分析——业务配置内容里
 * 引用连接坐标的深度分析不在本服务语义内（javadoc 诚实边界，两端点 VO 同款声明）。</p>
 *
 * <h3>null 与空集契约（relatedConnections:1848-1850 同款）</h3>
 * <ul>
 *   <li><b>null = 反查不可得</b>（降级）：查询异常 / 资源明细跨权限域且调用方无
 *       {@code infra:resource-locator:view}——前端不渲染对应区块，不得当作空清单；</li>
 *   <li><b>空集 = 确实没有</b>：该连接的同源坐标下没有活跃目录行 / 没有带 dataId 的
 *       定义坐标——是结论，正常渲染空态；</li>
 *   <li><b>连接不存在</b>：PUBLISHED 快照内查无该 connectionId → BizException
 *       「连接不存在或已过期」（verificationHistory 的 requireLocator 同款文案），
 *       与上面两态是第三件事，不混同。</li>
 * </ul>
 *
 * <h3>权限：为什么 related-resources 在服务里再做一次资源域检查</h3>
 * <p>端点粗门禁是 {@code infra:connection:view}（读详情同级，波14 契约）；但资源
 * <b>明细行</b>横跨资源域——{@code InfrastructureConnectionResourceCountService}
 * （V14）对同一个诱惑的三选一论证是本仓判例：物化计数尚且不能发给只有连接权的
 * 用户，明细行更不能。故本服务照抄其第三种取法：门禁不动，服务内检查
 * {@code infra:resource-locator:view}，无权返回 null（「反查不可得」，不是空集）。
 * related-configs 的坐标是连接快照自身的强类型列（连接域数据），无此问题。</p>
 *
 * <p>查询异常降级走 {@code InfrastructureSafeText.maskCredentialShaped}（P2-7 判例：
 * ex.getMessage() 可能呈凭据形态）；查询 SQL 全部在连接域 mapper
 * （读侧 join 目录表不改其域逻辑，与 catalog 侧反查连接表互为镜像）。</p>
 *
 * <p>Java 8：无 {@code Map.of} / {@code var} / {@code String#isBlank}。</p>
 */
@Service
public class InfrastructureConnectionRelationService {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureConnectionRelationService.class);

    /** 与 InfrastructureConnectionServiceImpl.CONNECTION_EXPIRED 同串（requireLocator 同款文案）。 */
    static final String CONNECTION_EXPIRED = "连接不存在或已过期";

    /** 与 InfrastructureUnifiedSearchService.PERMISSION_RESOURCE_LOCATOR_VIEW 同串。 */
    static final String PERMISSION_RESOURCE_LOCATOR_VIEW =
            InfrastructureUnifiedSearchService.PERMISSION_RESOURCE_LOCATOR_VIEW;

    private final InfrastructureConnectionSnapshotMapper snapshotMapper;
    private final InfrastructureSecurityContext securityContext;
    private final InfrastructureCatalogRuntime runtime;
    /**
     * 存在性闸门的第二来源（2026-11-26，§6.9 双接口口径不一致）：
     * get/list 从 L1 快照服务，反查只查 PUBLISHED 记录行；重启后两者短暂不齐时，
     * 同一个 id 会出现「看得到、反查说没有」。这个谓词回答「本进程正在服务的那份
     * 快照里有没有它」——null = 未装配（单测/旧宿主），行为回退到只看记录行。
     */
    private final java.util.function.Predicate<String> knownConnection;

    public InfrastructureConnectionRelationService(
            InfrastructureConnectionSnapshotMapper snapshotMapper,
            InfrastructureSecurityContext securityContext,
            InfrastructureCatalogRuntime runtime) {
        this(snapshotMapper, securityContext, runtime, (java.util.function.Predicate<String>) null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public InfrastructureConnectionRelationService(
            InfrastructureConnectionSnapshotMapper snapshotMapper,
            InfrastructureSecurityContext securityContext,
            InfrastructureCatalogRuntime runtime,
            org.springframework.beans.factory.ObjectProvider<InfrastructureConnectionSnapshotCache>
                    snapshotCache) {
        this(snapshotMapper, securityContext, runtime,
                toKnownConnectionPredicate(snapshotCache));
    }

    private static java.util.function.Predicate<String> toKnownConnectionPredicate(
            org.springframework.beans.factory.ObjectProvider<InfrastructureConnectionSnapshotCache> snapshotCache) {
        if (snapshotCache == null) {
            return null;
        }
        InfrastructureConnectionSnapshotCache cache = snapshotCache.getIfAvailable();
        return cache == null ? null : cache::containsConnection;
    }

    /** 测试注入口（包内）：不依赖 Spring 也能演练「L1 里有、记录行里没有」。 */
    InfrastructureConnectionRelationService(
            InfrastructureConnectionSnapshotMapper snapshotMapper,
            InfrastructureSecurityContext securityContext,
            InfrastructureCatalogRuntime runtime,
            java.util.function.Predicate<String> knownConnection) {
        if (snapshotMapper == null) {
            throw new IllegalArgumentException("Connection snapshot mapper is required");
        }
        if (securityContext == null) {
            throw new IllegalArgumentException("Security context is required");
        }
        if (runtime == null) {
            throw new IllegalArgumentException("Catalog runtime is required");
        }
        this.snapshotMapper = snapshotMapper;
        this.securityContext = securityContext;
        this.runtime = runtime;
        this.knownConnection = knownConnection;
    }

    /**
     * 端点1：连接→同源坐标下的活跃资源位置行，按 resourceKey 聚合成精简行
     * （environment 摘要 + 位置计数）。
     *
     * @return null=反查不可得（无资源域权限 / 查询异常）；空集=同源坐标下没有活跃资源行
     */
    public List<InfrastructureConnectionRelatedResourceVO> relatedResources(String connectionId) {
        return relatedResources(connectionId, callerMaySeeResourceDetails());
    }

    /**
     * 反查重载（2026-11-25，MCP 面）：判定权交给调用方。
     *
     * <p>为什么不能只用 {@link #relatedResources(String)}：那条链用
     * {@code securityContext.currentUser()} 判「有没有资源读权限」——MCP 请求没有
     * HTTP 会话，currentUser() 恒 null，于是**每个连接都返回 null**（生产实测 214/214
     * resourceCount=-1）。MCP 的身份是 API-key（principal 已带 permissions），
     * 由 invoker 判完再传进来才是同一口径；REST 侧仍走无参重载，行为不变。</p>
     */
    public List<InfrastructureConnectionRelatedResourceVO> relatedResources(
            String connectionId, boolean allowResourceDetails) {
        requirePublishedConnection(connectionId);
        if (!allowResourceDetails) {
            return null;
        }
        try {
            List<InfrastructureConnectionResourceLocationProjection> rows =
                    snapshotMapper.selectResourceLocationsByConnectionId(
                            runtime.origin().name(), connectionId);
            if (rows == null) {
                return null;
            }
            return aggregateByResourceKey(rows);
        } catch (RuntimeException ex) {
            // P2-7 判例：message 可能呈凭据形态（MySQL 拒绝形态等），过 mask 再进日志。
            log.warn("[Infrastructure] 连接→资源反查降级 null connectionId={} ex={}: {}",
                    connectionId, ex.getClass().getName(),
                    InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
            return null;
        }
    }

    /**
     * 有界分页反查：SQL 端直接下推 {@code LIMIT (bounded + 1)}，仅在发生截断时追加快速
     * {@code COUNT(DISTINCT resource_key)} 拿精确总数，避免 4 万行连接把全量对象物化进内存。
     */
    public io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourcesVO relatedResourcesPage(
            String connectionId, int limit) {
        return relatedResourcesPage(connectionId, limit, callerMaySeeResourceDetails());
    }

    public io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourcesVO relatedResourcesPage(
            String connectionId, int limit, boolean allowResourceDetails) {
        requirePublishedConnection(connectionId);
        if (!allowResourceDetails) {
            return null;
        }
        int bounded = Math.min(Math.max(limit, 1), 500);
        int sqlLimit = bounded + 1;
        String origin = runtime.origin().name();
        try {
            List<InfrastructureConnectionResourceLocationProjection> rows =
                    snapshotMapper.selectResourceLocationsByConnectionIdLimited(
                            origin, connectionId, sqlLimit);
            if (rows == null) {
                return null;
            }
            List<InfrastructureConnectionRelatedResourceVO> aggregated = aggregateByResourceKey(rows);
            boolean hitRowCap = rows.size() >= sqlLimit;
            boolean truncated = hitRowCap || aggregated.size() > bounded;
            List<InfrastructureConnectionRelatedResourceVO> page = aggregated.size() > bounded
                    ? new ArrayList<InfrastructureConnectionRelatedResourceVO>(aggregated.subList(0, bounded))
                    : aggregated;
            int total = aggregated.size();
            if (truncated) {
                try {
                    long exactCount = snapshotMapper.countDistinctResourcesByConnectionId(origin, connectionId);
                    if (exactCount >= page.size()) {
                        total = exactCount > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) exactCount;
                    }
                } catch (RuntimeException countEx) {
                    log.warn("[Infrastructure] 连接→资源精确计数降级 connectionId={} ex={}",
                            connectionId, countEx.getClass().getSimpleName());
                }
            }
            return new io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourcesVO(
                    total, truncated, page);
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] 连接→资源有界反查降级 null connectionId={} ex={}: {}",
                    connectionId, ex.getClass().getName(),
                    InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
            return null;
        }
    }

    /**
     * 端点2：连接→定义该连接的配置坐标列表（namespaceId/group/dataId，来自
     * PUBLISHED 快照记录行强类型列）。dataId 为空的行不构成「配置文件定义」，
     * 过滤后空集即「这条连接没有配置坐标来源」。
     *
     * @return null=反查不可得（查询异常）；空集=确实没有（含 dataId 全空的连接）
     */
    public List<InfrastructureConnectionRelatedConfigVO> relatedConfigs(String connectionId) {
        requirePublishedConnection(connectionId);
        try {
            List<InfrastructureConnectionConfigCoordinateProjection> rows =
                    snapshotMapper.selectConfigCoordinatesByConnectionId(connectionId);
            if (rows == null) {
                return null;
            }
            return distinctCoordinates(rows);
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] 连接→配置坐标反查降级 null connectionId={} ex={}: {}",
                    connectionId, ex.getClass().getName(),
                    InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
            return null;
        }
    }

    /**
     * 连接存在性守卫：PUBLISHED 快照内查无该 connectionId 即按「不存在」拒绝
     * （findPublishedLocatorSafely 同款：读不到 = 不可判存在 = 按不存在处理，
     * 不区分「库读失败」与「真不存在」——与既有连接端点口径一致）。
     */
    /** 存在性检查读到数据面故障时的专用文案：与「连接不存在」严格区分（2026-11-26）。 */
    static final String SNAPSHOT_READ_DEGRADED = "连接快照暂不可读（数据存储故障，稍后重试）";

    private void requirePublishedConnection(String connectionId) {
        if (connectionId == null || connectionId.trim().isEmpty()) {
            throw new BizException(CONNECTION_EXPIRED);
        }
        boolean exists;
        try {
            exists = snapshotMapper.selectPublishedRecordByConnectionId(connectionId) != null;
        } catch (RuntimeException ex) {
            // 2026-11-26 诚实性收口：读库失败 ≠ 连接不存在。此前一律按「不存在」上报，
            // MCP 层再翻成 INVALID_PARAMS——库打嗝被伪装成参数错误，AI 客户端会去改参数。
            // 2026-11-27：异常分支同样要过 L1 第二来源（此前只有「返回 null」才过）——
            // 生产里读库是抛 57014，于是 L1 里明明有的连接也在 related 上被判不可读。
            log.warn("[Infrastructure] 连接存在性检查读取失败 connectionId={} ex={}: {}",
                    connectionId, ex.getClass().getName(),
                    InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
            if (knownConnection != null && knownConnection.test(connectionId)) {
                exists = true;
            } else {
                throw new BizException(SNAPSHOT_READ_DEGRADED, ex);
            }
        }
        if (!exists && knownConnection != null) {
            exists = knownConnection.test(connectionId);
        }
        if (!exists) {
            throw new BizException(CONNECTION_EXPIRED);
        }
    }

    /**
     * 资源明细行的可见性由<b>资源域</b>决定——见类注释「权限」节
     * （InfrastructureConnectionResourceCountService 三选一判例的照抄）。
     */
    private boolean callerMaySeeResourceDetails() {
        InfraUser user = securityContext.currentUser();
        return user != null && user.hasPermission(PERMISSION_RESOURCE_LOCATOR_VIEW);
    }

    /** SQL 已 ORDER BY resource_key, environment——LinkedHashMap 保序聚合，出参稳定。 */
    private static List<InfrastructureConnectionRelatedResourceVO> aggregateByResourceKey(
            List<InfrastructureConnectionResourceLocationProjection> rows) {
        Map<String, List<InfrastructureConnectionResourceLocationProjection>> byKey =
                new LinkedHashMap<String, List<InfrastructureConnectionResourceLocationProjection>>();
        for (InfrastructureConnectionResourceLocationProjection row : rows) {
            if (row == null || blank(row.getResourceKey())) {
                continue;
            }
            List<InfrastructureConnectionResourceLocationProjection> group =
                    byKey.get(row.getResourceKey());
            if (group == null) {
                group = new ArrayList<InfrastructureConnectionResourceLocationProjection>();
                byKey.put(row.getResourceKey(), group);
            }
            group.add(row);
        }
        List<InfrastructureConnectionRelatedResourceVO> result =
                new ArrayList<InfrastructureConnectionRelatedResourceVO>(byKey.size());
        for (Map.Entry<String, List<InfrastructureConnectionResourceLocationProjection>> entry
                : byKey.entrySet()) {
            List<InfrastructureConnectionResourceLocationProjection> group = entry.getValue();
            InfrastructureConnectionResourceLocationProjection first = group.get(0);
            Set<String> environments = new LinkedHashSet<String>();
            for (InfrastructureConnectionResourceLocationProjection row : group) {
                if (!blank(row.getEnvironment())) {
                    environments.add(row.getEnvironment());
                }
            }
            result.add(new InfrastructureConnectionRelatedResourceVO(
                    entry.getKey(),
                    first.getLogicalResourceName(),
                    first.getDisplayName(),
                    first.getProductType(),
                    Collections.unmodifiableList(
                            new ArrayList<String>(environments)),
                    group.size()));
        }
        return Collections.unmodifiableList(result);
    }

    /** 坐标去重键 = namespaceId|group|dataId|environment（同坐标重复行只留一份）。 */
    private static List<InfrastructureConnectionRelatedConfigVO> distinctCoordinates(
            List<InfrastructureConnectionConfigCoordinateProjection> rows) {
        Set<String> seen = new LinkedHashSet<String>();
        List<InfrastructureConnectionRelatedConfigVO> result =
                new ArrayList<InfrastructureConnectionRelatedConfigVO>();
        for (InfrastructureConnectionConfigCoordinateProjection row : rows) {
            if (row == null || blank(row.getDataId())) {
                continue;
            }
            String dedupeKey = row.getNamespaceId() + "|" + row.getConfigGroup()
                    + "|" + row.getDataId() + "|" + row.getEnvironment();
            if (!seen.add(dedupeKey)) {
                continue;
            }
            result.add(new InfrastructureConnectionRelatedConfigVO(
                    row.getNamespaceId(),
                    row.getNamespaceName(),
                    row.getConfigGroup(),
                    row.getDataId(),
                    row.getConfigFormat(),
                    row.getEnvironment()));
        }
        return Collections.unmodifiableList(result);
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }
}

package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionResourceCountProjection;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionResourceCountMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 连接→资源关联计数的<b>读侧</b>（V14 {@code infra_connection_resource_count}）。
 *
 * <p>供详情抽屉的「在资源中心查看归属资源 · 38 项」。数字随连接<b>列表接口</b>
 * 一并返回，抽屉打开时无网络往返——这就是「抽屉首屏 0 额外请求」。</p>
 *
 * <h3>权限判断：这个数字横跨两个权限域，怎么定的</h3>
 *
 * <p>键是连接（{@code infra:connection:view} 的地盘），量的是资源
 * （{@code infra:resource-locator:view} 的地盘）。三种取法，只有第三种对：</p>
 * <ol>
 *   <li><b>沿用列表端点的 {@code infra:connection:view}</b> —— 错。物化表存的是
 *       <b>全量</b>计数，不含资源侧行级授权裁剪
 *       （{@code InfrastructureResourceCatalogMapper.TrustedLocationFilter} 按每个用户的
 *       {@code allowedCatalogLocations} 逐条比对 provider/env/region/instance/
 *       namespace/group/dataId/resourceType，每人一份，无法预聚合成一列数）。
 *       发给只有连接权的用户，等于隔着权限边界告诉他「这条连接底下挂着 38 个资源对象」
 *       ——Task 7 记过的「无连接查看权的用户可枚举连接维度分布」的镜像，
 *       也是 Task 8c 把 RESOURCE 挡在统一搜索可读白名单外的同一处缺口。</li>
 *   <li><b>把列表端点收紧成两权都要（{@code @PreAuthorize ... and ...}）</b> —— 更错。
 *       那会把只有连接查看权的用户整个挡在连接列表之外，而他本就有权看连接。
 *       Task 8c 对同一个诱惑做过同样的否决。</li>
 *   <li><b>端点粗门禁不动（{@code infra:connection:view}），裁剪在服务里按用户下推</b>
 *       —— 采用。没有资源域查看权的调用者拿到的是<b>空 map</b>，
 *       他照样看得到连接列表，只是每条连接的 {@code resourceCount} 是 null，
 *       前端据此不渲染那一行。形态与
 *       {@code InfrastructureUnifiedSearchQueryService}（端点 {@code or} 门禁 +
 *       按 {@code object_type} 下推 SQL）一致。</li>
 * </ol>
 *
 * <p><b>残余风险，如实记录</b>：持有资源域查看权、但 {@code allowedCatalogLocations}
 * 只覆盖一部分坐标的用户，拿到的仍是<b>该源的全量计数</b>而非他可见的子集——
 * 他可能看到「38 项」却只点得开 12 项。要消除它，得让计数按用户实时裁剪，
 * 那就回到了本表要避免的那次 95 万行 COUNT。<b>当前取舍：接受这个上界偏差，
 * 不接受跨权限域泄露</b>；真要精确到人，需要先有一套可预聚合的授权判据
 * （与 Task 8c 给 RESOURCE 分区留的 follow-up 是同一件事）。</p>
 *
 * <p><b>降级</b>：查询失败返回空 map，绝不上抛——抽屉里的一个数字没有资格
 * 决定连接列表能不能打开（Task 6 / Task 8b 同款判断）。</p>
 *
 * <p>Java 8：无 {@code Map.of} / {@code var} / {@code String#isBlank}。</p>
 */
@Service
public class InfrastructureConnectionResourceCountService {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureConnectionResourceCountService.class);

    /** 与 {@code InfrastructureUnifiedSearchService.PERMISSION_RESOURCE_LOCATOR_VIEW} 同串。 */
    static final String PERMISSION_RESOURCE_LOCATOR_VIEW =
            InfrastructureUnifiedSearchService.PERMISSION_RESOURCE_LOCATOR_VIEW;

    private final InfrastructureConnectionResourceCountMapper mapper;
    private final InfrastructureSecurityContext securityContext;
    private final InfrastructureCatalogRuntime runtime;

    public InfrastructureConnectionResourceCountService(
            InfrastructureConnectionResourceCountMapper mapper,
            InfrastructureSecurityContext securityContext,
            InfrastructureCatalogRuntime runtime) {
        if (mapper == null) {
            throw new IllegalArgumentException("Connection resource count mapper is required");
        }
        if (securityContext == null) {
            throw new IllegalArgumentException("Security context is required");
        }
        if (runtime == null) {
            throw new IllegalArgumentException("Catalog runtime is required");
        }
        this.mapper = mapper;
        this.securityContext = securityContext;
        this.runtime = runtime;
    }

    /**
     * 取本页连接的归属资源计数。
     *
     * @param snapshotVersion 当前发布代际；缺失则不查（不锁代际会退化成
     *                        {@code connection_id} 上的全表扫描）
     * @param connectionIds   本页连接 id；null / 空白项剔除并去重，清洗后为空则不查
     * @return connectionId → 计数。<b>缺席即「不知道」</b>，与「0 项」是两件事：
     *         前者不该渲染任何数字，后者该显示「暂无归属资源」。
     *         无权限 / 无命中 / 查询失败一律返回空 map
     */
    public Map<String, Long> countsByConnectionId(String snapshotVersion,
                                                  Collection<String> connectionIds) {
        return countsByConnectionId(snapshotVersion, connectionIds,
                callerMaySeeResourceCardinality());
    }

    /**
     * 带显式可见性的重载（MCP 清册，2026-11-25）。
     *
     * <p>MCP 调用没有宿主会话（{@code securityContext.currentUser()} 恒 null），走无参
     * 重载会 fail-closed 成空 map——清册会把「本 key 无权看」静默写成「没有资源」。
     * 调用方已按 key 的 {@code infra:resource-locator:view} 显式判过时传 true；
     * 无权仍传 false，语义与无参重载完全一致（空 map 即「不知道」）。</p>
     */
    public Map<String, Long> countsByConnectionId(String snapshotVersion,
                                                  Collection<String> connectionIds,
                                                  boolean allowed) {
        if (!allowed) {
            return Collections.emptyMap();
        }
        if (snapshotVersion == null || snapshotVersion.trim().isEmpty()) {
            return Collections.emptyMap();
        }
        List<String> ids = sanitize(connectionIds);
        if (ids.isEmpty()) {
            return Collections.emptyMap();
        }
        List<InfrastructureConnectionResourceCountProjection> rows;
        try {
            rows = mapper.selectByConnectionIds(runtime.origin().name(), snapshotVersion, ids);
        } catch (RuntimeException failure) {
            // 刻意降级：连接列表是主干页面，抽屉里的一个数字不该让它 500。
            log.warn("连接资源计数读取失败，已降级为不显示计数 snapshotVersion={} size={}",
                    snapshotVersion, ids.size(), failure);
            return Collections.emptyMap();
        }
        if (rows == null) {
            return Collections.emptyMap();
        }
        Map<String, Long> counts = new LinkedHashMap<String, Long>();
        for (InfrastructureConnectionResourceCountProjection row : rows) {
            // 脏行一律跳过：把 null 计数塞进 map 会让「不知道」以「0 项」的形态出现。
            if (row == null || row.getConnectionId() == null || row.getResourceCount() == null) {
                continue;
            }
            counts.put(row.getConnectionId(), row.getResourceCount());
        }
        return counts;
    }

    /**
     * 资源基数的可见性由<b>资源域</b>决定，不是连接域——见类注释的三选一。
     * 未登录 / 无权限集 / 无该权限一律 fail-closed。
     */
    private boolean callerMaySeeResourceCardinality() {
        InfraUser user = securityContext.currentUser();
        return user != null && user.hasPermission(PERMISSION_RESOURCE_LOCATOR_VIEW);
    }

    /** 剔除 null / 空白并保序去重。 */
    private static List<String> sanitize(Collection<String> connectionIds) {
        LinkedHashSet<String> unique = new LinkedHashSet<String>();
        if (connectionIds != null) {
            for (String id : connectionIds) {
                if (id != null && !id.trim().isEmpty()) {
                    unique.add(id);
                }
            }
        }
        return new ArrayList<String>(unique);
    }
}

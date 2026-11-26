package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceLogicalGroupMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 启动行数校验（D2/R1 兜底）：汇总表与 catalog 活跃组数不一致即后台全量重建；
 * 2.0.0 起同样校验检索投影（infra_resource_search_doc 行数 ≠ 组行数即删后全量重灌）。
 * 触发时机：全部单例就绪后（SmartInitializingSingleton），daemon 线程异步跑——
 * 重建可能数分钟（83 万行级 catalog），绝不堵宿主启动。校验/重建任何失败只记日志。
 * 2.0.0：memory-search-enabled 开关移除，随 starter 无条件装配。
 */
@Component
public class InfrastructureLogicalGroupBootstrapChecker implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureLogicalGroupBootstrapChecker.class);

    private final InfrastructureModuleProperties properties;
    private final InfrastructureCatalogRuntime runtime;
    private final InfrastructureResourceLogicalGroupMapper groupMapper;
    private final InfrastructureResourceCatalogMapper catalogMapper;
    private final InfrastructureLogicalGroupMaintenanceService maintenance;
    private final InfrastructureResourceSearchDocMapper docMapper;
    private final InfraSearchDocMaintainer docMaintainer;
    private final InfrastructureUnifiedSearchDocMapper unifiedDocMapper;
    private final InfraUnifiedSearchDocMaintainer unifiedDocMaintainer;
    /**
     * 2.0.192：启动洪峰错峰——本检查要扫 1.4M 行 catalog 的 DISTINCT（共享 qa 库实测
     * 冷读数分钟），启动即跑会把首轮用户请求一起拖死。延迟执行（默认 2 分钟），
     * 期间交互读先拿到热池；检查本身幂等，晚 2 分钟不影响正确性。
     */
    @org.springframework.beans.factory.annotation.Value(
            "${infrastructure.catalog.bootstrap-check-delay-millis:120000}")
    private long bootstrapCheckDelayMillis = 120_000L;
    /** 2.0.193：单次失败（共享库停摆期常见 5s 超时）不应把对账拖到下一次重启。 */
    @org.springframework.beans.factory.annotation.Value(
            "${infrastructure.catalog.bootstrap-check-retry-millis:600000}")
    private long bootstrapCheckRetryMillis = 600_000L;

    public InfrastructureLogicalGroupBootstrapChecker(
            InfrastructureModuleProperties properties,
            InfrastructureCatalogRuntime runtime,
            InfrastructureResourceLogicalGroupMapper groupMapper,
            InfrastructureResourceCatalogMapper catalogMapper,
            InfrastructureLogicalGroupMaintenanceService maintenance,
            InfrastructureLogicalGroupSnapshotStore snapshotStore,
            InfrastructureResourceSearchDocMapper docMapper,
            InfraSearchDocMaintainer docMaintainer,
            InfrastructureUnifiedSearchDocMapper unifiedDocMapper,
            InfraUnifiedSearchDocMaintainer unifiedDocMaintainer) {
        if (properties == null || runtime == null || groupMapper == null
                || catalogMapper == null || maintenance == null || snapshotStore == null
                || docMapper == null || docMaintainer == null
                || unifiedDocMapper == null || unifiedDocMaintainer == null) {
            throw new IllegalArgumentException("Logical group bootstrap checker dependencies are required");
        }
        this.properties = properties;
        this.runtime = runtime;
        this.groupMapper = groupMapper;
        this.catalogMapper = catalogMapper;
        this.maintenance = maintenance;
        this.docMapper = docMapper;
        this.docMaintainer = docMaintainer;
        this.unifiedDocMapper = unifiedDocMapper;
        this.unifiedDocMaintainer = unifiedDocMaintainer;
    }

    @Override
    public void afterSingletonsInstantiated() {
        Thread checker = new Thread(() -> {
            if (!sleepQuietly(bootstrapCheckDelayMillis)) {
                return;
            }
            for (int attempt = 1; attempt <= 3; attempt++) {
                if (tryCheckAndRebuild()) {
                    return;
                }
                if (attempt < 3 && !sleepQuietly(bootstrapCheckRetryMillis)) {
                    return;
                }
            }
            log.warn("[LOGICAL-GROUP] bootstrap check gave up after 3 attempts");
        }, "infrastructure-logical-group-check");
        checker.setDaemon(true);
        checker.start();
    }

    private static boolean sleepQuietly(long millis) {
        if (millis <= 0L) {
            return true;
        }
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** 同步执行体（测试直调；运行时在 daemon 线程内）。启用/origin 守卫收在本方法内——直接调用同样安全。 */
    void checkAndRebuild() {
        tryCheckAndRebuild();
    }

    /** @return 是否完整成功（任一步骤抛异常即 false，供启动重试循环判据）。 */
    boolean tryCheckAndRebuild() {
        if (runtime.origin() != InfrastructureCatalogOrigin.REAL
                || properties.getResourceCatalog() == null
                || !properties.getResourceCatalog().isEnabled()) {
            return true;
        }
        try {
            long groupRows = groupMapper.countByOrigin(runtime.origin());
            /*
             * 2.0.198：先比「投影 doc 行数 vs 组行数」两个廉价 count(1)（24/48MB 表），
             * 相等即跳过 catalog 的 1.4M 行 DISTINCT——共享 qa 库实测这步冷读要分钟级，
             * 每次重启都把首轮用户请求一起拖死。行数不等（真漂移的常见形态）仍走完整
             * 校验；身份级偷换（等量增删）留给 reconcile 的 upsert 自愈，代价可接受。
             */
            long docRowsBefore = docMapper.countByOrigin(runtime.origin());
            if (docRowsBefore == groupRows) {
                log.info("[LOGICAL-GROUP] bootstrap check consistent by cheap counts groups={}",
                        groupRows);
                checkUnifiedSearchDocProjection();
                return true;
            }
            List<String> identities = catalogMapper.selectDistinctActiveIdentities(runtime.origin());
            int catalogGroups = identities == null ? -1 : identities.size();
            if (catalogGroups >= 0 && groupRows == catalogGroups) {
                log.info("[LOGICAL-GROUP] bootstrap check consistent groups={}", groupRows);
            } else {
                log.warn("[LOGICAL-GROUP] bootstrap check diverged: rollupRows={} catalogGroups={} — rebuilding",
                        groupRows, catalogGroups);
                maintenance.rebuildAll(runtime.origin());
            }
            checkSearchDocProjection();
            // 置于资源投影对账之后：统一文档的 RESOURCE 分区是从投影推导的，
            // 先让投影自身对完账，这里读到的一定是新鲜投影。
            checkUnifiedSearchDocProjection();
            return true;
        } catch (RuntimeException exception) {
            // 校验/重建失败绝不阻断启动；检索侧快照未就绪会自动降级 SQL 直查
            log.error("[LOGICAL-GROUP] bootstrap check failed: {}", exception.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * 2.0.0 检索投影对账（规格 D2）：doc 行数 ≠ 组行数即判漂移——交由 Maintainer
     * 的 rebuildProjection（单事务 deleteByOrigin + set-based INSERT…SELECT 全量
     * 重灌，口径与 V5 逐字一致）原子重算，不再拉全量组行到 Java 逐行 upsert。
     * 置于组校验/重建之后，重灌读到的一定是新鲜组行；失败只记日志（下次启动重试，幂等可重跑）。
     */
    private void checkSearchDocProjection() {
        InfrastructureCatalogOrigin origin = runtime.origin();
        try {
            long docRows = docMapper.countByOrigin(origin);
            long groupRows = groupMapper.countByOrigin(origin);
            if (docRows == groupRows) {
                log.info("[SEARCH-DOC] bootstrap check consistent docs={}", docRows);
                return;
            }
            log.warn("[SEARCH-DOC] bootstrap check diverged: docRows={} groupRows={} — rebuilding projection",
                    docRows, groupRows);
            docMaintainer.rebuildProjection(origin);
        } catch (RuntimeException exception) {
            log.error("[SEARCH-DOC] bootstrap projection check failed: {}",
                    exception.getClass().getSimpleName());
        }
    }

    /**
     * 统一搜索文档（V11）的启动对账：RESOURCE 分区按行数判漂移后整段重算，
     * PLATFORM_LINK 分区无条件重算（几十行量级，重算比对账便宜）。
     *
     * <p><b>刷新节奏，逐类写明</b>——三类对象的新鲜度**不一样**，这是有意的取舍
     * 而不是遗漏：</p>
     * <ul>
     *   <li>CONNECTION —— 每次快照发布后刷新（StoreImpl.publish 尾部），最新；</li>
     *   <li>PLATFORM_LINK —— 每次增删改后刷新（PlatformLinkServiceImpl），最新；</li>
     *   <li>RESOURCE —— **只在启动对账与投影重灌时刷新**。增量 reconcile
     *       （InfrastructureLogicalGroupMaintenanceService:199 的 upsertResourceDocs）**没有**挂
     *       统一文档维护：那是在 reconcile 的事务内部，而本表的重算是整分区
     *       set-based（83 万行量级），既不能按每次 reconcile 跑一遍，也不能挂进
     *       reconcile 事务（本表故障必须降级、不得回滚事实表写入）。
     *       净效果：两次启动之间新扫描出来的资源，命令面板搜不到，
     *       资源页搜得到。这是一个**已知且有界**的缺口，不是 bug 掩盖——
     *       要闭掉它需要一条按 identity 的行级增量路径 + 独立事务，
     *       那是一次单独的改动。</li>
     * </ul>
     *
     * <p>失败只记日志：统一文档是命令面板的二级索引，不该让它阻断启动。</p>
     */
    private void checkUnifiedSearchDocProjection() {
        InfrastructureCatalogOrigin origin = runtime.origin();
        try {
            long unifiedResourceRows =
                    unifiedDocMapper.countByObjectType(InfraUnifiedSearchDocMaintainer.RESOURCE);
            long docRows = docMapper.countByOrigin(origin);
            if (unifiedResourceRows != docRows) {
                log.warn("[UNIFIED-DOC] resource partition diverged: unified={} docs={} — rebuilding",
                        unifiedResourceRows, docRows);
                unifiedDocMaintainer.refreshResourceDocsQuietly(origin);
            } else {
                log.info("[UNIFIED-DOC] resource partition consistent rows={}", unifiedResourceRows);
            }
            unifiedDocMaintainer.refreshPlatformLinkDocsQuietly();
        } catch (RuntimeException exception) {
            log.error("[UNIFIED-DOC] bootstrap projection check failed: {}",
                    exception.getClass().getSimpleName());
        }
    }
}

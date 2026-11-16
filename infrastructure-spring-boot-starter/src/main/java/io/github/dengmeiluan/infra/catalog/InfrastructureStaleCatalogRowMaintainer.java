package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureDataSourceConfig;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;

/**
 * 2026-09-24 stale 失活批（审计遗漏①根治）：源整体下线/失联后，{@code markInactive}
 * 的「连续缺失计数」无人触发——它只覆盖本轮被扫描的源；死源目录行永久 active，
 * 污染目录计数与检索（实测 abs_asset_info uat 孤行、equity_penetration_shareholder
 * 全族 lastSeen 停在 8/18，一个月无人清理，TABLE 分片形态拆行 88% 为此类死行）。
 *
 * <p>本任务按 last_seen_at 全局扫尾失活（阈值 {@code staleRowDeactivationDays}，
 * 默认 14 天，&lt;=0 关闭），并在同事务内重灌 logical_group 与检索投影——失活不刷
 * 投影 = 白失活。失活可自愈：源回归后重扫 upsert ON CONFLICT 刷回 active=true。</p>
 *
 * <p>事务采用按名注入的 {@link InfrastructureDataSourceConfig#TRANSACTION_TEMPLATE_BEAN}
 * （@Scheduled 入口不经代理，@Transactional 同方法不生效；@Qualifier 注入宿主自动
 * 装配的模板会绑 @Primary MySQL 管理器，PG 语句 autocommit——2.0.5 事故同款，
 * 见 InfraConnectionResourceCountMaintainer 先例）。调度异常就地吞掉：定时任务
 * 上抛会让调度线程终止，失败只记 WARN 等下一轮。</p>
 */
@Component
public class InfrastructureStaleCatalogRowMaintainer {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureStaleCatalogRowMaintainer.class);

    private final InfrastructureResourceCatalogMapper catalogMapper;
    private final InfrastructureLogicalGroupMaintenanceService logicalGroupMaintenance;
    private final InfraSearchDocMaintainer searchDocMaintainer;
    private final InfrastructureModuleProperties properties;
    private final InfrastructureCatalogRuntime runtime;
    private final TransactionTemplate transactionTemplate;

    public InfrastructureStaleCatalogRowMaintainer(
            InfrastructureResourceCatalogMapper catalogMapper,
            InfrastructureLogicalGroupMaintenanceService logicalGroupMaintenance,
            InfraSearchDocMaintainer searchDocMaintainer,
            InfrastructureModuleProperties properties,
            InfrastructureCatalogRuntime runtime,
            @Qualifier(InfrastructureDataSourceConfig.TRANSACTION_TEMPLATE_BEAN)
            TransactionTemplate transactionTemplate) {
        this.catalogMapper = catalogMapper;
        this.logicalGroupMaintenance = logicalGroupMaintenance;
        this.searchDocMaintainer = searchDocMaintainer;
        this.properties = properties;
        this.runtime = runtime;
        this.transactionTemplate = transactionTemplate;
    }

    /** fixedDelay 调度入口：首轮延迟错开启动扫描，异常吞掉保调度活性。 */
    @Scheduled(fixedDelayString =
            "${infrastructure.resource-catalog.stale-deactivation-fixed-delay-millis:21600000}",
            initialDelayString =
            "${infrastructure.resource-catalog.stale-deactivation-initial-delay-millis:300000}")
    public void scheduledDeactivation() {
        try {
            deactivateStaleRows();
        } catch (RuntimeException exception) {
            log.warn("[STALE-SWEEP] deactivation failed msg={}",
                    exception.getMessage());
        }
    }

    /**
     * 失活 stale 行并原子重灌两层投影；返回失活行数（0 行时不做投影重建——
     * 无变化的全量重灌是纯浪费）。
     */
    public long deactivateStaleRows() {
        if (runtime.origin() != InfrastructureCatalogOrigin.REAL) {
            return 0;
        }
        InfrastructureModuleProperties.ResourceCatalog catalog = properties.getResourceCatalog();
        if (catalog == null || !catalog.isEnabled()
                || catalog.getStaleRowDeactivationDays() <= 0) {
            return 0;
        }
        Long deactivated = transactionTemplate.execute(status -> deactivateInsideTransaction());
        return deactivated == null ? 0 : deactivated;
    }

    private long deactivateInsideTransaction() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime staleBefore = now.minusDays(
                properties.getResourceCatalog().getStaleRowDeactivationDays());
        int rows = catalogMapper.deactivateStaleRows(runtime.origin(), staleBefore, now);
        if (rows > 0) {
            log.info("[STALE-SWEEP] deactivating stale catalog rows count={} staleBefore={}",
                    rows, staleBefore);
            logicalGroupMaintenance.rebuildAll(runtime.origin());
            searchDocMaintainer.rebuildProjection(runtime.origin());
        }
        return rows;
    }
}

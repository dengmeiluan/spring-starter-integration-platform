package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.vo.InfrastructureStaleRefreshVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 周期「陈旧来源定向刷新」（2026-11-25，2.0.162）。
 *
 * <p>补上「最新」的自动化那一半：{@code census.scan} 能看见哪条连接的元数据旧了，
 * {@code refresh-stale} 能只刷旧源；本类把后者按节拍跑起来——<b>单轮限量、最旧优先</b>，
 * 于是每个来源最迟在「来源数 / 单轮上限 × 间隔」内被刷新一次，而不是每轮无差别全量重扫。
 * 对中间件的压力上界 = 每 {@code stale-refresh-fixed-delay-millis} 最多
 * {@code stale-refresh-max-sources} 个来源各一次只读枚举。</p>
 *
 * <p>默认关闭（{@code stale-refresh-enabled=false}）：这是生产行为，由宿主显式打开；
 * 目录扫描总开关（{@code resource-catalog.enabled}）关闭时本任务静默不动——否则每轮都
 * 抛 {@code SOURCE_DISABLED} 刷日志。生产写底线不变：{@code refresh-stale} 只接受
 * dev/qa/uat（调度器侧 fail-closed），本类不绕过。</p>
 */
@Component
public class InfrastructureStaleRefreshSchedule {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureStaleRefreshSchedule.class);

    private final InfrastructureModuleProperties properties;
    private final InfrastructureResourceScanScheduler scanScheduler;

    public InfrastructureStaleRefreshSchedule(
            InfrastructureModuleProperties properties,
            InfrastructureResourceScanScheduler scanScheduler) {
        if (properties == null || scanScheduler == null) {
            throw new IllegalArgumentException("Stale refresh schedule dependencies are required");
        }
        this.properties = properties;
        this.scanScheduler = scanScheduler;
    }

    @Scheduled(fixedDelayString =
            "${infrastructure.resource-catalog.stale-refresh-fixed-delay-millis:600000}",
            initialDelayString =
            "${infrastructure.resource-catalog.stale-refresh-initial-delay-millis:120000}")
    public void refreshStaleOnSchedule() {
        InfrastructureModuleProperties.ResourceCatalog catalog = properties.getResourceCatalog();
        if (catalog == null || !catalog.isStaleRefreshEnabled() || !catalog.isEnabled()) {
            return;
        }
        try {
            InfrastructureStaleRefreshVO result = scanScheduler.refreshStaleSources(
                    null,
                    catalog.getStaleRefreshOlderThanSeconds(),
                    catalog.getStaleRefreshMaxSources(),
                    null,
                    false);
            log.info("[STALE-REFRESH] windowSeconds={} candidates={} selected={} refreshed={} "
                            + "partial={} failed={} skippedFresh={} skippedBackoff={} truncated={}",
                    result.getWindowSeconds(), result.getCandidates(), result.getSelected(),
                    result.getRefreshed(), result.getPartial(), result.getFailed(),
                    result.getSkippedFresh(), result.getSkippedBackoff(), result.isTruncated());
        } catch (RuntimeException exception) {
            // 周期任务绝不能因一次失败停摆（Spring 会继续按 fixedDelay 调度，但日志要给因）。
            log.warn("[STALE-REFRESH] round failed: {}", exception.getMessage(), exception);
        }
    }
}
package io.github.dengmeiluan.infra.catalog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

/**
 * 启动后台预热资源目录的聚合面（2026-11-26 克隆库切换实测）。
 *
 * <p>判据：resource-locator 六页首访（重启后缓存为空）里 `options` 与 `catalog-stats`
 * 各约 **2.6s**（全量目录 1.4M 行聚合），把该路由的 ready 推到 4.2s，超出 2s 预算；
 * 预热后同一路由 **1.29s**（options 128ms / stats 37ms / search 350ms）。
 *
 * <p>预热口径：以「全部可见」作用域（view+config 全放行）计算聚合——缓存键按授权
 * 来源集（allowed）分桶，管理员/全权用户的键即由此预热命中；受限用户仍按自身键
 * 现算（不越权共享缓存）。
 *
 * <p>纪律同连接快照预热：优化不是功能——任何失败只记 debug，不影响启动或冒烟；
 * 延迟错峰由 {@code infrastructure.resource-locator.warmup-delay-millis} 控制
 * （默认 12s，避开启动洪峰）。
 */
@Component
public class InfrastructureResourceLocatorWarmup
        implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureResourceLocatorWarmup.class);

    private final ObjectProvider<InfrastructureResourceLocatorServiceImpl> locator;
    private final InfrastructureModuleProperties properties;
    private final long warmupDelayMillis;

    public InfrastructureResourceLocatorWarmup(
            ObjectProvider<InfrastructureResourceLocatorServiceImpl> locator,
            InfrastructureModuleProperties properties,
            @Value("${infrastructure.resource-locator.warmup-delay-millis:12000}")
            long warmupDelayMillis) {
        this.locator = locator;
        this.properties = properties;
        this.warmupDelayMillis = Math.max(0L, warmupDelayMillis);
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        if (properties == null || !properties.isEnabled()) {
            return;
        }
        Thread warmup = new Thread(this::warm, "infra-locator-warmup");
        warmup.setDaemon(true);
        warmup.start();
    }

    private void warm() {
        if (warmupDelayMillis > 0L) {
            try {
                Thread.sleep(warmupDelayMillis);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        InfrastructureResourceLocatorServiceImpl service = locator.getIfAvailable();
        if (service == null) {
            return;
        }
        InfrastructureAccessScope all = new InfrastructureAccessScope(true, true);
        long started = System.currentTimeMillis();
        try {
            service.options(all);
            service.catalogStats(all);
            log.info("[infra-warmup] 资源目录聚合已预热 {}ms（首访不再付全量聚合成本）",
                    System.currentTimeMillis() - started);
        } catch (RuntimeException failure) {
            log.debug("[infra-warmup] 资源目录预热跳过（不影响功能）: {}", failure.toString());
        }
    }
}

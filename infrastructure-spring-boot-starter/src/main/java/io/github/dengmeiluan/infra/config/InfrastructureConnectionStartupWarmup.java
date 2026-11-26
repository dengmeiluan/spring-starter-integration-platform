package io.github.dengmeiluan.infra.config;

import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

/**
 * 启动后台预热连接快照（2026-11-24，用户「所有加载 ≤2s」）。
 *
 * <p>冷启动后的第一次 {@code /connections/list}（控制台首屏、MCP agent 的第一个问题）
 * 要付 DB 快照装载 + 来源状态组装的成本——宿主 329 条实测 **2.08–2.6s**，超出页面与
 * MCP 共用的 2s 预算；预热后再调 150–200ms。预热在 {@code ApplicationReadyEvent}
 * 之后用守护线程跑一次 list，不阻塞启动、不与调用线程抢 ClassLoader 初始化。
 *
 * <p>纪律：预热是**优化不是功能**——任何失败（数据源未就绪、迁移未跑、来源不可达）
 * 只记 debug，绝不影响启动或冒烟；宿主可通过 {@code infrastructure.enabled=false}
 * 整体关闭（此时本监听器直接返回）。
 */
@Component
public class InfrastructureConnectionStartupWarmup
        implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger LOG =
            LoggerFactory.getLogger(InfrastructureConnectionStartupWarmup.class);

    private final ObjectProvider<InfrastructureConnectionService> connectionService;
    private final InfrastructureModuleProperties properties;
    /** 2.0.192：启动洪峰错峰（见 SearchWarmUp 同款注释）。 */
    private final long warmupDelayMillis;

    public InfrastructureConnectionStartupWarmup(
            ObjectProvider<InfrastructureConnectionService> connectionService,
            InfrastructureModuleProperties properties,
            @org.springframework.beans.factory.annotation.Value(
                    "${infrastructure.connection.warmup-delay-millis:10000}") long warmupDelayMillis) {
        this.connectionService = connectionService;
        this.properties = properties;
        this.warmupDelayMillis = Math.max(0L, warmupDelayMillis);
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        if (properties == null || !properties.isEnabled()) {
            return;
        }
        Thread warmup = new Thread(this::warm, "infra-connection-warmup");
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
        InfrastructureConnectionService service = connectionService.getIfAvailable();
        if (service == null) {
            return;
        }
        long started = System.currentTimeMillis();
        try {
            service.list(new InfrastructureConnectionQuery());
            LOG.info("[infra-warmup] 连接快照已预热 {}ms（首调不再付冷启动成本）",
                    System.currentTimeMillis() - started);
        } catch (RuntimeException failure) {
            LOG.debug("[infra-warmup] 预热跳过（不影响功能）: {}", failure.toString());
        }
    }
}

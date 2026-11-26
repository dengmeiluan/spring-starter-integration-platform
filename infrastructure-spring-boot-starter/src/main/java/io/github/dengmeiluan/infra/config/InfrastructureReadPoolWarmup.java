package io.github.dengmeiluan.infra.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;

/**
 * 交互读池（infrastructureReadDataSource）启动预热（2.0.224）。
 *
 * <p><b>为什么需要</b>：读池是**懒初始化**的——Hikari 在第一条 getConnection 时才建连。
 * 重启后的第一个交互请求（实测 20:55 的 MCP 统一检索）恰好承担了这次冷启动，
 * 建连遇到共享 PolarDB 的打嗝就整条请求失败（DATA_STORE_UNAVAILABLE，用户看到
 * 「数据存储不可用」而不是数据）。维护池由既有预热链覆盖，读池此前没有任何预热。</p>
 *
 * <p><b>纪律</b>：预热只是加分项——任何失败都不得拦住启动，也不得影响请求路径；
 * 线程 daemon、延迟可配、有限重试。预热成功只记一行 info（生产日志可对账）。</p>
 */
@Component
public class InfrastructureReadPoolWarmup implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureReadPoolWarmup.class);

    private final ObjectProvider<DataSource> readDataSource;
    private final long warmupDelayMillis;
    private final int attempts;

    public InfrastructureReadPoolWarmup(
            @Qualifier("infrastructureReadDataSource") ObjectProvider<DataSource> readDataSource,
            @Value("${infrastructure.read-pool.warmup-delay-millis:2000}") long warmupDelayMillis,
            @Value("${infrastructure.read-pool.warmup-attempts:3}") int attempts) {
        this.readDataSource = readDataSource;
        this.warmupDelayMillis = Math.max(0L, warmupDelayMillis);
        this.attempts = Math.max(1, attempts);
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        Thread warmup = new Thread(this::warm, "infra-read-pool-warmup");
        warmup.setDaemon(true);
        warmup.start();
    }

    void warm() {
        DataSource dataSource = readDataSource.getIfAvailable();
        if (dataSource == null) {
            return;
        }
        if (warmupDelayMillis > 0L) {
            try {
                Thread.sleep(warmupDelayMillis);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try (Connection connection = dataSource.getConnection();
                 Statement statement = connection.createStatement()) {
                statement.execute("select 1");
                log.info("[infra-warmup] 交互读池已预热 {}ms 尝试 {}（首个交互请求不再付冷启动成本）",
                        Long.valueOf(warmupDelayMillis), Integer.valueOf(attempt));
                return;
            } catch (Exception failure) {
                log.debug("[infra-warmup] 交互读池预热第 {} 次失败：{}",
                        Integer.valueOf(attempt), failure.toString());
                if (attempt < attempts) {
                    try {
                        Thread.sleep(2_000L);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        }
        log.warn("[infra-warmup] 交互读池预热 {} 次均失败（不拦启动；首个交互请求自付冷启动）",
                Integer.valueOf(attempts));
    }
}

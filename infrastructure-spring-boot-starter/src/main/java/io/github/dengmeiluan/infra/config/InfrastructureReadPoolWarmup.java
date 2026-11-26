package io.github.dengmeiluan.infra.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;

/**
 * 交互读池（infrastructureReadDataSource）启动预热（2.0.225）。
 *
 * <p><b>为什么需要</b>：读池是**懒初始化**的——Hikari 在第一条 getConnection 时才建连。
 * 重启后的第一个交互请求（实测 20:55/21:10 的 MCP 统一检索）恰好承担了这次冷启动，
 * 建连遇到共享 PolarDB 的打嗝就整条请求失败（DATA_STORE_UNAVAILABLE，用户看到
 * 「数据存储不可用」而不是数据）。维护池由既有预热链覆盖，读池此前没有任何预热。</p>
 *
 * <p><b>为什么用 BeanFactory 按名直取而不是 ObjectProvider&lt;DataSource&gt; + @Qualifier</b>：
 * 本 starter 的数据源 Bean 被 candidateGuard 标记 setAutowireCandidate(false)（防宿主
 * 按类型双候选启动失败），候选标记**连 @Qualifier 也一并屏蔽**——首版用注入式写法
 * 在 2.0.224 上实测根本没被注入（warmup 静默跳过，读池仍由首个请求冷启动）。
 * 按名 getBean 不受候选标记影响，与 SqlSessionFactory/事务管理器的既定判例同源。</p>
 *
 * <p><b>纪律</b>：预热只是加分项——任何失败都不得拦住启动，也不得影响请求路径；
 * 线程 daemon、延迟可配、有限重试。预热成功只记一行 info（生产日志可对账）。</p>
 */
@Component
public class InfrastructureReadPoolWarmup implements ApplicationListener<ApplicationReadyEvent> {

    static final String READ_DATASOURCE_BEAN = "infrastructureReadDataSource";

    private static final Logger log = LoggerFactory.getLogger(InfrastructureReadPoolWarmup.class);

    private final BeanFactory beanFactory;
    private final long warmupDelayMillis;
    private final int attempts;

    public InfrastructureReadPoolWarmup(
            // 不用参数注入：候选标记连 @Qualifier 一起屏蔽（见类注释），按名直取。
            BeanFactory beanFactory,
            @Value("${infrastructure.read-pool.warmup-delay-millis:2000}") long warmupDelayMillis,
            @Value("${infrastructure.read-pool.warmup-attempts:3}") int attempts) {
        this.beanFactory = beanFactory;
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
        if (beanFactory == null || !beanFactory.containsBean(READ_DATASOURCE_BEAN)) {
            return;
        }
        DataSource dataSource = beanFactory.getBean(READ_DATASOURCE_BEAN, DataSource.class);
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

package io.github.dengmeiluan.infra.host.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * 后台任务调度器。
 *
 * <p><b>为什么必须显式声明</b>：本服务是「把 starter 全部定时任务搬过来自己跑」的那个进程——
 * 连接刷新、资源目录扫描、快照/审计保留期清理、检索投影自愈全部是 {@code @Scheduled}。
 * 不声明 {@link TaskScheduler} 时 Spring Boot 会退化成<b>单线程</b>默认调度器
 * （启动日志会打 {@code No TaskScheduler/ScheduledExecutorService bean found}）：
 * 一次资源目录全量扫描就能把后面的 cron 清理任务全部堵住，表现为「清理没跑、磁盘涨」。
 *
 * <p>线程名前缀刻意与主站的 {@code quotehub-scheduler-} 区分，便于在混合部署的机器上
 * 一眼看出线程属于哪个进程（jstack / 日志都能对上）。</p>
 *
 * <p>错误处理：单个任务抛异常只记 ERROR，绝不让调度线程死掉——否则后续任务永久停摆，
 * 而现象只是「数据不再更新」，极难排查。</p>
 */
@Configuration
public class HostSchedulingConfig {

    private static final Logger log = LoggerFactory.getLogger(HostSchedulingConfig.class);

    @Bean
    public TaskScheduler taskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(4);
        scheduler.setThreadNamePrefix("quotehub-infra-scheduler-");
        scheduler.setRemoveOnCancelPolicy(true);
        // 停机时等在跑的任务收尾，避免「扫描写库写到一半被 kill」
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(30);
        scheduler.setErrorHandler(error -> log.error("[QuoteHubInfraHost] 定时任务执行失败", error));
        return scheduler;
    }
}

package io.github.dengmeiluan.infra.config;

import io.github.dengmeiluan.infra.spi.InMemoryInfrastructureCache;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.InfrastructureCache;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.RedisInfrastructureCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisTemplate;

/**
 * starter 自动配置入口。
 *
 * <p>@AutoConfigureAfter 用 name 形式（不引入类加载要求）：starter 注册了
 * SqlSessionFactory 类型 Bean，若先于宿主 MybatisAutoConfiguration 处理会静默抑制
 * 宿主 sqlSessionFactory（其 @ConditionalOnMissingBean 判定被抢跑），宿主 mapper
 * 按类型注入时被接管。
 *
 * <p>SPI 守卫由本类显式 @Bean 注册（Bean 名固定 infrastructureSpiGuard），
 * 供迁移 Bean @DependsOn 引用，保证守卫先于迁移执行；enabled=false 时类级条件
 * 对 @Bean 方法同样生效，守卫一并跳过。
 *
 * <p>F2 静默防护：审计 SPI 走默认 no-op 注册分支（宿主未提供实现）时各打一行
 * 启动 WARN——审计事件被丢弃是 SAFE-12 合规风险，不得静默。
 */
@Configuration
@ConditionalOnProperty(prefix = "infrastructure", name = "enabled", matchIfMissing = true)
@AutoConfigureAfter(name = {
        "org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration",
        "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration"})
@EnableConfigurationProperties({InfrastructureProperties.class,
        io.github.dengmeiluan.infra.export.ProductionExportProperties.class})
@ComponentScan("io.github.dengmeiluan.infra")
@Import({
        InfrastructureMyBatisConfig.class,
        InfrastructureSchemaConfig.class,
        io.github.dengmeiluan.infra.audit.InfrastructureSecurityAuditAutoConfiguration.class
})
public class InfrastructureAutoConfiguration {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureAutoConfiguration.class);

    @Bean
    public InfrastructureSpiGuard infrastructureSpiGuard() {
        return new InfrastructureSpiGuard();
    }

    /**
     * 2.0.0 pg_search 扩展探针（规格 D7 fail-fast）：V5 迁移的 BM25 索引要求扩展先装好，
     * 探针在启动期核验并给 DBA 安装指引。@DependsOn 与 InfrastructureResourceScanScheduler
     * 同款按名引用——真实迁移（flyway 在场）与 no-op 占位（flyway 缺席）两侧该名恒存在；
     * 迁移先于探针执行的顺序由 @Import 配置与本地 Bean 的注册顺序共同保证
     * （SmartInitializingSingleton 回调按注册序）。enabled = flyway.enabled || schema.autoDdl，
     * 双关时探针静默跳过（无迁移则无从要求扩展在场）。
     */
    @Bean
    @DependsOn("infrastructureSchemaMigrator")
    public InfrastructurePgSearchGuard infrastructurePgSearchGuard(
            org.springframework.beans.factory.BeanFactory beanFactory,
            InfrastructureProperties properties) {
        // 按名直取独立 PG 数据源（与 schemaMigrator 同款守卫，防宿主双候选）
        return new InfrastructurePgSearchGuard(
                beanFactory.getBean("infrastructureDataSource", javax.sql.DataSource.class),
                properties.getFlyway().isEnabled() || properties.getSchema().isAutoDdl());
    }

    /** 多重 LIKE 的 trgm 索引建议（超 20 万行且缺索引才 WARN；失败不阻断启动）。 */
    @Bean
    @DependsOn("infrastructureSchemaMigrator")
    public InfrastructureSearchLikeIndexAdvisor infrastructureSearchLikeIndexAdvisor(
            org.springframework.beans.factory.BeanFactory beanFactory,
            InfrastructureProperties properties) {
        return new InfrastructureSearchLikeIndexAdvisor(
                beanFactory.getBean("infrastructureDataSource", javax.sql.DataSource.class),
                properties.getFlyway().isEnabled() || properties.getSchema().isAutoDdl());
    }

    @Bean
    @ConditionalOnMissingBean
    public InfrastructureAuditLogger infrastructureAuditLogger() {
        log.warn("[Infrastructure] 宿主未提供 InfrastructureAuditLogger 实现，审计事件将被丢弃（SAFE-12 合规风险）；请提供实现或确认无需审计");
        return new NoOpInfrastructureAuditLogger();
    }

    @Bean
    @ConditionalOnMissingBean
    public InfrastructureAuditEnrichment infrastructureAuditEnrichment() {
        log.warn("[Infrastructure] 宿主未提供 InfrastructureAuditEnrichment 实现，审计增强字段将被丢弃；请提供实现或确认无需审计增强");
        return new NoOpInfrastructureAuditEnrichment();
    }

    /**
     * 内存兜底：三级链最后一级。宿主自定义 InfrastructureCache 或
     * RedisCacheConfiguration 已注册 Redis 实现时，@ConditionalOnMissingBean 让位。
     */
    @Bean
    @ConditionalOnMissingBean
    public InfrastructureCache infrastructureCache() {
        log.info("[Infrastructure] cache=in-memory（未检测到宿主 RedisTemplate 或自定义 InfrastructureCache）");
        return new InMemoryInfrastructureCache();
    }

    /**
     * 生产导出守卫（2026-11-24，用户点名「超管 + 同网段 + RSA」）：
     * 配置默认全关——不配 = 生产导出一律拒绝，测试域导出不受影响。
     */
    @Bean
    @ConditionalOnMissingBean
    public io.github.dengmeiluan.infra.export.ProductionExportGuard infrastructureProductionExportGuard(
            io.github.dengmeiluan.infra.export.ProductionExportProperties properties,
            InfrastructureCache cache,
            com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        return new io.github.dengmeiluan.infra.export.ProductionExportGuard(properties, cache, objectMapper);
    }

    /** OAuth 授权码/令牌（60s code → 120s 一次性 token，绑定用户 + IP）。 */
    @Bean
    @ConditionalOnMissingBean
    public io.github.dengmeiluan.infra.export.ConnectionExportAuthorizationService
    infrastructureConnectionExportAuthorizationService(
            io.github.dengmeiluan.infra.export.ProductionExportGuard guard,
            InfrastructureCache cache,
            com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        return new io.github.dengmeiluan.infra.export.ConnectionExportAuthorizationService(
                guard, cache, objectMapper);
    }

    /** 实时状态 SSE 广播中心（有界订阅者 + 20s 心跳保活 + 异步非阻塞扇出）。 */
    @Bean("infrastructureCancelContextFilter")
    @ConditionalOnMissingBean(name = "infrastructureCancelContextFilter")
    public org.springframework.boot.web.servlet.FilterRegistrationBean<
            io.github.dengmeiluan.infra.web.InfrastructureCancelContextFilter>
    infrastructureCancelContextFilter() {
        org.springframework.boot.web.servlet.FilterRegistrationBean<
                io.github.dengmeiluan.infra.web.InfrastructureCancelContextFilter> registration =
                new org.springframework.boot.web.servlet.FilterRegistrationBean<
                        io.github.dengmeiluan.infra.web.InfrastructureCancelContextFilter>();
        registration.setFilter(new io.github.dengmeiluan.infra.web.InfrastructureCancelContextFilter());
        registration.addUrlPatterns("/api/infrastructure/*");
        registration.setOrder(
                org.springframework.boot.autoconfigure.security.SecurityProperties.DEFAULT_FILTER_ORDER - 5);
        return registration;
    }

    /** 实时状态 SSE 广播中心（有界订阅者 + 20s 心跳保活 + 异步非阻塞扇出）。 */
    @Bean("infrastructureStatusSseHub")
    @ConditionalOnMissingBean
    public io.github.dengmeiluan.infra.web.sse.InfrastructureStatusSseHub infrastructureStatusSseHub(
            org.springframework.beans.factory.ObjectProvider<com.fasterxml.jackson.databind.ObjectMapper>
                    objectMapperProvider) {
        return new io.github.dengmeiluan.infra.web.sse.InfrastructureStatusSseHub(
                objectMapperProvider == null ? null : objectMapperProvider.getIfAvailable());
    }

    /** 实时状态 SSE 端点（/api/infrastructure/events/stream，首帧零 DB 热快照）。 */
    @Bean("infrastructureStatusSseController")
    @ConditionalOnMissingBean
    public io.github.dengmeiluan.infra.web.sse.InfrastructureStatusSseController
    infrastructureStatusSseController(
            io.github.dengmeiluan.infra.web.sse.InfrastructureStatusSseHub sseHub,
            org.springframework.beans.factory.ObjectProvider<
                    io.github.dengmeiluan.infra.core.InfrastructureConnectionSnapshotCache> snapshotCacheProvider,
            org.springframework.beans.factory.ObjectProvider<
                    io.github.dengmeiluan.infra.catalog.InfrastructureResourceLocatorServiceImpl> locatorProvider,
            org.springframework.beans.factory.ObjectProvider<
                    io.github.dengmeiluan.infra.catalog.InfrastructureResourceScanScheduler> scanSchedulerProvider) {
        return new io.github.dengmeiluan.infra.web.sse.InfrastructureStatusSseController(
                sseHub,
                snapshotCacheProvider == null ? null : snapshotCacheProvider.getIfAvailable(),
                locatorProvider == null ? null : locatorProvider.getIfAvailable(),
                scanSchedulerProvider == null ? null : scanSchedulerProvider.getIfAvailable());
    }

    /**
     * RedisTemplate 在场时的二级实现。@ConditionalOnClass 隔离在嵌套配置类：
     * 无 data-redis 的宿主上本类整体不激活，方法签名不触发 RedisTemplate 类加载。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(RedisTemplate.class)
    public static class RedisCacheConfiguration {

        private static final Logger redisLog =
                LoggerFactory.getLogger(RedisCacheConfiguration.class);

        @Bean("infrastructureRedisCache")
        @ConditionalOnBean(RedisTemplate.class)
        @ConditionalOnMissingBean(InfrastructureCache.class)
        public InfrastructureCache redisInfrastructureCache(
                RedisTemplate<String, Object> redisTemplate) {
            redisLog.info("[Infrastructure] cache=redis（检测到宿主 RedisTemplate）");
            return new RedisInfrastructureCache(redisTemplate);
        }
    }
}

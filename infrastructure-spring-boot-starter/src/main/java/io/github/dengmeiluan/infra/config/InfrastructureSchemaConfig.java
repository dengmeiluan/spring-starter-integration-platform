package io.github.dengmeiluan.infra.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;

import javax.sql.DataSource;

/**
 * schema 迁移装配。flyway-core 为 provided：宿主声明才激活迁移；
 * 类缺失时本配置整体跳过，由 InfrastructureSchemaFallbackConfig 打 WARN 兜底。
 * 类级条件用 name 形式（ASM 元数据判定），保证 flyway 缺席时 JVM 不加载本类。
 */
@Configuration
@ConditionalOnClass(name = "org.flywaydb.core.Flyway")
public class InfrastructureSchemaConfig {

    /**
     * @DependsOn("infrastructureSpiGuard")：SPI 守卫必须先于迁移就绪——
     * SecurityContext 缺失时守卫在启动期即失败，迁移不应在注定失败的上下文上先跑。
     */
    @Bean
    @DependsOn("infrastructureSpiGuard")
    public InfrastructureSchemaMigrator infrastructureSchemaMigrator(
            org.springframework.beans.factory.BeanFactory beanFactory,
            InfrastructureProperties properties) {
        // 按名直取：infrastructureDataSource 已退出 autowire 候选（防宿主双候选），
        // 参数注入（含 @Qualifier）会被候选标记一并屏蔽
        return new InfrastructureSchemaMigrator(
                beanFactory.getBean("infrastructureDataSource", DataSource.class), properties);
    }
}

package io.github.dengmeiluan.infra.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

/**
 * flyway-core 缺席时的兜底：默认仅 WARN 提示 schema 迁移未执行（不阻断宿主启动）；
 * 宿主置 infrastructure.schema.auto-ddl=true 时启动期自动执行内嵌迁移脚本建表。
 * 经自动配置的 @ComponentScan 拾取（不在 @Import 列表中）。
 */
@Configuration
@ConditionalOnMissingClass("org.flywaydb.core.Flyway")
public class InfrastructureSchemaFallbackConfig implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureSchemaFallbackConfig.class);

    private final InfrastructureProperties properties;
    private final org.springframework.beans.factory.BeanFactory beanFactory;

    /**
     * 1.0.17：按名直取 infrastructureDataSource——独立 PG 数据源已退出类型候选，
     * ObjectProvider 按类型取会错拿宿主 @Primary MySQL，故注入 BeanFactory 按名解析。
     */
    public InfrastructureSchemaFallbackConfig(InfrastructureProperties properties,
                                              org.springframework.beans.factory.BeanFactory beanFactory) {
        this.properties = properties;
        this.beanFactory = beanFactory;
    }

    /**
     * 同名 no-op 占位 Bean：InfrastructureResourceScanScheduler 的
     * {@code @DependsOn("infrastructureSchemaMigrator")} 按 Bean 名解析（不看类型），
     * flyway 缺席时真实 InfrastructureSchemaMigrator 不装配，缺此占位即启动失败
     * （A component required a bean named 'infrastructureSchemaMigrator' that could not be found）。
     *
     * <p>返回类型刻意用 SmartInitializingSingleton 接口而非 InfrastructureSchemaMigrator：
     * 后者 import org.flywaydb 类，flyway 缺席的宿主上方法签名一旦引用该类，
     * 类加载即 NoClassDefFoundError；接口形态保证本配置与工厂方法签名均不触碰 flyway 类型。
     *
     * <p>与 InfrastructureSchemaConfig 的条件互斥（@ConditionalOnMissingClass vs
     * {@code @ConditionalOnClass(name=...)}），同名 Bean 无双注册风险。
     */
    @Bean("infrastructureSchemaMigrator")
    public SmartInitializingSingleton infrastructureSchemaMigrator() {
        // no-op：WARN 由本类 afterSingletonsInstantiated 输出；flyway 缺席本无迁移可执行
        return () -> {
        };
    }

    @Override
    public void afterSingletonsInstantiated() {
        if (!properties.getSchema().isAutoDdl()) {
            log.warn("[Infrastructure] 宿主未提供 flyway-core，schema 迁移未执行；"
                    + "如需 starter 管理表结构请宿主声明 flyway-core，"
                    + "或置 infrastructure.schema.auto-ddl=true 由 starter 启动期自动建表");
            return;
        }
        if (!beanFactory.containsBean("infrastructureDataSource")) {
            throw new IllegalStateException(
                    "[Infrastructure] auto-ddl 已开启但 infrastructureDataSource 未装配，无法执行建表");
        }
        DataSource dataSource = beanFactory.getBean("infrastructureDataSource", DataSource.class);
        new InfrastructureSchemaScriptRunner().run(new JdbcTemplate(dataSource),
                properties.getFlyway().getLocations());
    }
}

package io.github.dengmeiluan.infra.audit;

import io.github.dengmeiluan.infra.config.InfrastructureDataSourceResolver;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;

import javax.sql.DataSource;

/** Shared JDBC lock provider for config synchronization and audit maintenance. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(LockProvider.class)
public class InfrastructureMaintenanceLockConfiguration {

    @Bean(name = "infrastructureMaintenanceLockProvider")
    @DependsOn("infrastructureSchemaMigrator")
    @ConditionalOnMissingBean(LockProvider.class)
    @ConditionalOnBean(DataSource.class)
    public LockProvider infrastructureMaintenanceLockProvider(
            BeanFactory beanFactory, ObjectProvider<DataSource> dataSources) {
        DataSource dataSource = InfrastructureDataSourceResolver.resolveMaintenanceDataSource(
                beanFactory, dataSources);
        if (dataSource == null) {
            throw new IllegalStateException("No infrastructure maintenance DataSource available");
        }
        return new JdbcTemplateLockProvider(
                new JdbcTemplateLockProvider.Configuration.Builder()
                .withJdbcTemplate(new org.springframework.jdbc.core.JdbcTemplate(dataSource))
                .usingDbTime()
                .build());
    }
}

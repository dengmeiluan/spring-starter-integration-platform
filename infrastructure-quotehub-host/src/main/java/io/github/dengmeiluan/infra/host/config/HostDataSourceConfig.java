package io.github.dengmeiluan.infra.host.config;

import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

/**
 * 主业务库（QuoteHub MySQL）数据源。
 *
 * <p><b>为什么显式声明而不是交给 {@code DataSourceAutoConfiguration}</b>：starter 的
 * {@code InfrastructureDataSourceConfig} 会在同一批自动配置里注册 {@code infrastructureDataSource}
 * （PG），它与 {@code DataSourceAutoConfiguration#dataSource} 的条件（{@code @ConditionalOnMissingBean(DataSource.class)}）
 * 存在装配顺序竞争——谁先注册谁赢。显式声明一个 {@code @Primary} 的 {@code dataSource}
 * 把结果钉死：QuoteHub MySQL 永远是主数据源，infra PG 数据源被 starter 自己标记为
 * 「非自动装配候选」（{@code setAutowireCandidate(false)}），因此 MyBatis / JdbcTemplate /
 * MCP 密钥与调用审计（{@code infra_mcp_key} / {@code infra_mcp_call}）都只会落到 MySQL。</p>
 *
 * <p>只读引用换来审计与权限的同源：{@code sys_audit_log} 与 {@code sys_user/sys_menu}
 * 是 QuoteHub 已有表，本服务不建自己的库、不跑 Flyway（{@code spring.flyway.enabled=false}）。</p>
 */
@Configuration
public class HostDataSourceConfig {

    private static final Logger log = LoggerFactory.getLogger(HostDataSourceConfig.class);

    @Bean
    @Primary
    @ConfigurationProperties(prefix = "spring.datasource")
    public DataSourceProperties hostDataSourceProperties() {
        return new DataSourceProperties();
    }

    /** 主库连接池：绑定 {@code spring.datasource.hikari.*}。 */
    @Bean
    @Primary
    @ConfigurationProperties(prefix = "spring.datasource.hikari")
    public HikariDataSource dataSource(DataSourceProperties hostDataSourceProperties) {
        HikariDataSource dataSource = hostDataSourceProperties
                .initializeDataSourceBuilder()
                .type(HikariDataSource.class)
                .build();
        // 只打印驱动名，不打印 JDBC URL / 账号：连接串属于部署细节，不进日志
        log.info("[QuoteHubInfraHost] 主业务库（QuoteHub MySQL）数据源已装配，driver={}",
                dataSource.getDriverClassName());
        return dataSource;
    }

    /**
     * 显式绑定到主库的 JdbcTemplate：审计落库、JWT 过滤器查用户/权限、内部同步健康检查共用。
     *
     * <p>显式声明同时避免了「两个 DataSource 时按类型注入不唯一」的隐患——starter 的
     * PG 数据源虽已退出候选，但没有 @Primary 时语义完全依赖 starter 的内部约定。</p>
     */
    @Bean
    public JdbcTemplate jdbcTemplate(DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }
}

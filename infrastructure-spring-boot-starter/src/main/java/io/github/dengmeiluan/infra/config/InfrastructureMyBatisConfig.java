package io.github.dengmeiluan.infra.config;

import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import javax.sql.DataSource;

/**
 * starter 独立的 SqlSessionFactory，与宿主 MyBatis 隔离（Bean 名前缀 infrastructure）。
 * DataSource 不加 @Qualifier：依赖宿主 @Primary 语义。
 *
 * <p>infrastructureSqlSessionFactory 退出按类型自动注入候选（autowireCandidate=false）：
 * 宿主走 MyBatis 自动配置（MybatisAutoConfiguration 的 sqlSessionFactory，无自定义
 * @Primary）时，宿主 mapper 按类型注入 SqlSessionFactory 若把本 Bean 也算入候选，
 * 双候选无法裁决，NoUniqueBeanDefinitionException 启动失败；退出候选后按类型注入
 * 只见宿主自身的 sqlSessionFactory。starter 自身 @MapperScan(sqlSessionFactoryRef =
 * "infrastructureSqlSessionFactory") 为按名显式引用，不受候选标记影响。
 *
 * <p>实现说明：@Bean(defaultCandidate=false) 是 Spring Framework 6.1 才引入的属性，
 * 本 starter 编译基线与目标宿主均在 Spring 5.x（Boot 2.3/2.7），不可用；其 6.1 内部
 * 实现亦是将 Bean 定义 setAutowireCandidate(false)。故此处以 static
 * BeanFactoryPostProcessor 在 Bean 实例化前完成同等标记，语义与
 * defaultCandidate=false 完全等价。static 方法声明：避免触发所在 @Configuration
 * 类的提前实例化。
 */
@Configuration
@MapperScan(basePackages = "io.github.dengmeiluan.infra.mapper",
        sqlSessionFactoryRef = "infrastructureSqlSessionFactory")
public class InfrastructureMyBatisConfig {

    /**
     * 1.0.17：存储底座强制 PG——BeanFactory 按名直取 infrastructureDataSource（starter 独立 PG
     * 数据源）。不能参数注入：该 Bean 已 setAutowireCandidate(false)（防宿主按类型注入双候选），
     * 候选标记连 @Qualifier 也一并屏蔽；按名 getBean 不受候选标记影响。
     */
    @Bean("infrastructureSqlSessionFactory")
    public SqlSessionFactoryBean infrastructureSqlSessionFactory(
            org.springframework.beans.factory.BeanFactory beanFactory) throws Exception {
        DataSource dataSource = beanFactory.containsBean("infrastructureRoutingDataSource")
                ? beanFactory.getBean("infrastructureRoutingDataSource", DataSource.class)
                : beanFactory.getBean("infrastructureDataSource", DataSource.class);
        SqlSessionFactoryBean factoryBean = new SqlSessionFactoryBean();
        factoryBean.setDataSource(dataSource);
        // mapper 目录暂为空：classpath* 通配零匹配返回空数组，SqlSessionFactoryBean 跳过装载不报错；
        // 后续 SQL 映射文件落 src/main/resources/mapper/infrastructure/ 即被自动装载
        factoryBean.setMapperLocations(new PathMatchingResourcePatternResolver()
                .getResources("classpath*:mapper/infrastructure/*.xml"));
        factoryBean.setTypeAliasesPackage("io.github.dengmeiluan.infra.entity");
        return factoryBean;
    }

    /**
     * 将 infrastructureSqlSessionFactory 的 Bean 定义标记为非自动装配候选（理由见类级 javadoc）。
     * containsBeanDefinition 守卫：enabled=false 之外的条件化裁剪场景下防御性跳过。
     */
    @Bean
    public static BeanFactoryPostProcessor infrastructureSqlSessionFactoryCandidateGuard() {
        return beanFactory -> {
            if (beanFactory.containsBeanDefinition("infrastructureSqlSessionFactory")) {
                beanFactory.getBeanDefinition("infrastructureSqlSessionFactory")
                        .setAutowireCandidate(false);
            }
        };
    }

    /**
     * infrastructureDataSource 同款守卫：宿主按类型注入 DataSource（如宿主 MyBatis 自动配置）
     * 若把 infra PG 数据源算入候选，与宿主库双候选必炸；退出候选后宿主只见自身数据源，
     * infra 侧引用一律按名 getBean。
     */
    @Bean
    public static BeanFactoryPostProcessor infrastructureDataSourceCandidateGuard() {
        return beanFactory -> {
            String[] names = {"infrastructureDataSource", "infrastructureReadDataSource",
                    "infrastructureRoutingDataSource"};
            for (String name : names) {
                if (beanFactory.containsBeanDefinition(name)) {
                    beanFactory.getBeanDefinition(name).setAutowireCandidate(false);
                }
            }
        };
    }
}

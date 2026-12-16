package io.github.dengmeiluan.infra.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InfrastructureTransactionTemplateConfigTest {

    @Test
    void transactionTemplateBindsToInfraPgManagerNotHostPrimary() {
        // 2026-08-20 20:52 事故回归锁：连接快照发布链路的编程式事务历史上注入宿主
        // Boot 自动装配的 TransactionTemplate（绑 @Primary MySQL 管理器）——PG 语句
        // autocommit，发布事务名存实亡：markSnapshotPublished 状态翻转先提交，
        // 随后 rewriteConnectionSearchDocs 被连接级故障打断且无法回滚，快照 PUBLISHED
        // 而投影停在上代 snapshot_version（连接列表按 origin+snapshot_version 口径
        // 命中 0 行，双实例连接中心归零）。模板必须绑 infrastructureTransactionManager。
        InfrastructureDataSourceConfig config = new InfrastructureDataSourceConfig();
        PlatformTransactionManager infraManager = mock(PlatformTransactionManager.class);
        BeanFactory beanFactory = mock(BeanFactory.class);
        when(beanFactory.getBean(
                eq(InfrastructureDataSourceConfig.TRANSACTION_MANAGER_BEAN),
                eq(PlatformTransactionManager.class)))
                .thenReturn(infraManager);

        TransactionTemplate template =
                config.infrastructureTransactionTemplate(beanFactory);

        assertSame(infraManager, template.getTransactionManager(),
                "发布事务模板必须显式绑 infra PG 事务管理器（宿主 @Primary 是 MySQL）");
    }

    @Test
    void transactionManagerBindsRoutingDataSourceWhenPresent() {
        // 2.0.218 回归锁：事务管理器与 SqlSessionFactory 必须绑同一个 DataSource 实例，
        // 否则事务内 mapper 语句各自取新连接 autocommit——SET LOCAL 豁免无效、
        // 原子双写失效（克隆库实测：结构保留选择仍按 5s 被杀、统一检索分区反复漂移）。
        InfrastructureDataSourceConfig config = new InfrastructureDataSourceConfig();
        DataSource routing = mock(DataSource.class);
        BeanFactory beanFactory = mock(BeanFactory.class);
        when(beanFactory.containsBean("infrastructureRoutingDataSource")).thenReturn(true);
        when(beanFactory.getBean("infrastructureRoutingDataSource", DataSource.class))
                .thenReturn(routing);

        PlatformTransactionManager manager = config.infrastructureTransactionManager(beanFactory);

        assertSame(routing, ((DataSourceTransactionManager) manager).getDataSource(),
                "事务管理器必须与 SqlSessionFactory 共用路由数据源，事务内语句才共享连接");
    }

    @Test
    void transactionManagerFallsBackToMaintenanceDataSourceWithoutRouting() {
        InfrastructureDataSourceConfig config = new InfrastructureDataSourceConfig();
        DataSource maintenance = mock(DataSource.class);
        BeanFactory beanFactory = mock(BeanFactory.class);
        when(beanFactory.containsBean("infrastructureRoutingDataSource")).thenReturn(false);
        when(beanFactory.getBean(InfrastructureDataSourceConfig.DATASOURCE_BEAN, DataSource.class))
                .thenReturn(maintenance);

        PlatformTransactionManager manager = config.infrastructureTransactionManager(beanFactory);

        assertSame(maintenance, ((DataSourceTransactionManager) manager).getDataSource(),
                "未启用路由双池（无 datasource.url 场景）时必须回退维护池，保持旧语义");
    }
}

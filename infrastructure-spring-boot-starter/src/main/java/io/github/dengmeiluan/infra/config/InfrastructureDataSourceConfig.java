package io.github.dengmeiluan.infra.config;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import javax.sql.DataSource;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 1.0.17：infra 独立 PG 数据源——资源目录/连接中心存储底座强制 PG，不再跟随宿主 MySQL。
 *
 * <p>背景：资源定位的任意子串检索在 MySQL 上是全表扫描（前导通配不走索引，83 万行实测 25-35s）；
 * 迁 PG 后裸 LIKE 即 130-200ms（QA PolarDB PG 87 万行 POC 实测），内存检索随之退役。
 *
 * <p>强制语义：infrastructure.enabled=true 时 {@code infrastructure.datasource.url} 必填，
 * 缺省直接启动失败并给接入指引——宁缺毋滥，不允许悄悄回落宿主库（方言已全面 PG 化，
 * 回落宿主 MySQL 只会在运行期以难懂的 SQL 语法错误炸开）。
 *
 * <p>Bean 名前缀 infrastructure，退出按类型自动装配候选（与 SqlSessionFactory 同款守卫）：
 * 宿主按类型注入 DataSource 时只见宿主自身的 @Primary 数据源，双候选不打架。
 */
@Configuration
public class InfrastructureDataSourceConfig implements DisposableBean {

    static final String DATASOURCE_BEAN = "infrastructureDataSource";

    /** 事务管理器 bean 名（starter 内 @Transactional 显式指定，见类注释）。 */
    public static final String TRANSACTION_MANAGER_BEAN = "infrastructureTransactionManager";

    /** 连接快照发布事务模板 bean 名（发布链路编程式事务显式绑定，见 bean 注释）。 */
    public static final String TRANSACTION_TEMPLATE_BEAN = "infrastructureTransactionTemplate";

    private final List<ScheduledExecutorService> keepaliveExecutors =
            new CopyOnWriteArrayList<ScheduledExecutorService>();

    @Override
    public void destroy() {
        for (ScheduledExecutorService executor : keepaliveExecutors) {
            executor.shutdownNow();
        }
        keepaliveExecutors.clear();
    }

    int activeKeepaliveExecutorCount() {
        int active = 0;
        for (ScheduledExecutorService executor : keepaliveExecutors) {
            if (!executor.isShutdown()) {
                active++;
            }
        }
        return active;
    }

    @Bean(DATASOURCE_BEAN)
    @org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean(name = DATASOURCE_BEAN)
    public DataSource infrastructureDataSource(InfrastructureProperties properties) {
        return buildPool(properties, "infrastructure-pg", false);
    }

    /** 交互读独立池（2.0.185）：HTTP 请求线程专用，连接等待 1.5s 快速失败。 */
    @Bean(name = "infrastructureReadDataSource")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "infrastructure.datasource", name = "url")
    @ConditionalOnMissingBean(name = "infrastructureReadDataSource")
    public DataSource infrastructureReadDataSource(InfrastructureProperties properties) {
        return buildPool(properties, "infrastructure-pg-read", true);
    }

    /**
     * 按线程路由的双池数据源（2.0.185）：HTTP 交互走 read 池，调度/扫描/预热走维护池。
     * 只给 infrastructureSqlSessionFactory 与事务管理器使用（2.0.218 起事务管理器
     * 与 SqlSessionFactory 必须同源，否则事务内语句不共享连接——见事务管理器 Bean 注释）。
     */
    @Bean(name = "infrastructureRoutingDataSource")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "infrastructure.datasource", name = "url")
    @ConditionalOnMissingBean(name = "infrastructureRoutingDataSource")
    public DataSource infrastructureRoutingDataSource(final BeanFactory beanFactory) {
        DataSource maintenance = beanFactory.getBean(DATASOURCE_BEAN, DataSource.class);
        DataSource read = beanFactory.getBean("infrastructureReadDataSource", DataSource.class);
        org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource routing =
                new org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource() {
                    @Override
                    protected Object determineCurrentLookupKey() {
                        return InfrastructureReadRoute.interactive() ? "read" : "maintenance";
                    }
                };
        java.util.Map<Object, Object> targets = new java.util.HashMap<Object, Object>();
        targets.put("read", read);
        targets.put("maintenance", maintenance);
        routing.setTargetDataSources(targets);
        routing.setDefaultTargetDataSource(maintenance);
        routing.afterPropertiesSet();
        return routing;
    }

    private HikariDataSource buildPool(InfrastructureProperties properties, String poolName,
                                       boolean interactive) {
        InfrastructureProperties.Datasource ds = properties.getDatasource();
        if (!StringUtils.hasText(ds.getUrl())) {
            throw new IllegalStateException(
                    "[Infrastructure] 1.0.17 起存储底座强制 PostgreSQL：请配置 "
                            + "infrastructure.datasource.url/username/password（jdbc:postgresql://...）。"
                            + "资源目录检索已迁 PG（内存检索退役），不再跟随宿主 MySQL。"
                            + "若暂不启用本 starter，请置 infrastructure.enabled=false。");
        }
        HikariDataSource dataSource = new HikariDataSource();
        dataSource.setDriverClassName(ds.getDriverClassName());
        dataSource.setJdbcUrl(ds.getUrl());
        dataSource.setUsername(ds.getUsername());
        dataSource.setPassword(ds.getPassword());
        dataSource.setPoolName(poolName);
        if (interactive) {
            // 交互读池：快速失败（1.5s）+ 更高并发上限（默认 12）+ 2 条热备连接，保障只读检索与 MCP 热路径低延迟
            dataSource.setConnectionTimeout(1_500L);
            dataSource.setMaximumPoolSize(Math.max(4, ds.getReadMaxPoolSize()));
            dataSource.setMinimumIdle(2);
        } else {
            // 维护/异步写池：5s 获取连接预算，供 Flyway、快照同步、批量审计与目录扫描使用
            dataSource.setConnectionTimeout(5_000L);
            dataSource.setMaximumPoolSize(Math.max(2, ds.getMaintenanceMaxPoolSize()));
            dataSource.setMinimumIdle(1);
        }
        long maxLifetime = Math.max(60_000L, ds.getMaxLifetimeMs());
        long idleTimeout = Math.min(Math.max(30_000L, ds.getIdleTimeoutMs()), maxLifetime - 60_000L);
        dataSource.setMaxLifetime(maxLifetime);
        // 显式设 idleTimeout < maxLifetime，消除 HikariCP 启动 WARN 并启用空闲连接自动回收
        dataSource.setIdleTimeout(idleTimeout);

        // 读写语句超时严格分池：读池 5s 防退化慢查询拖垮池；维护池 120s 保障 Flyway/大表重建/快照同步不被误杀
        int statementTimeoutMs = interactive
                ? Math.max(1_000, ds.getReadStatementTimeoutMs())
                : Math.max(10_000, ds.getMaintenanceStatementTimeoutMs());
        dataSource.addDataSourceProperty("options", "-c statement_timeout=" + statementTimeoutMs);

        // pgjdbc 极致读写性能参数：
        //   - reWriteBatchedInserts=true：将 JDBC batchUpdate 改写为多值 INSERT，批量审计/同步吞吐提升 5x-15x
        //   - prepareThreshold=3 + preparedStatementCacheQueries=256/16MiB：热点查询服务端预编译缓存，免重复规划
        //   - tcpKeepAlive=true：OS 级 TCP 心跳，防止云端中间盒静默断连
        dataSource.addDataSourceProperty("reWriteBatchedInserts", "true");
        dataSource.addDataSourceProperty("prepareThreshold", "3");
        dataSource.addDataSourceProperty("preparedStatementCacheQueries", "256");
        dataSource.addDataSourceProperty("preparedStatementCacheSizeMiB", "16");
        dataSource.addDataSourceProperty("tcpKeepAlive", "true");

        // 挂死免疫与建连快速失败：建连 5s/10s，读包 socketTimeout 随池分层（读池 60s / 维护池 150s）
        dataSource.addDataSourceProperty("socketTimeout", interactive ? "60" : "150");
        dataSource.addDataSourceProperty("connectTimeout", "5");
        dataSource.addDataSourceProperty("loginTimeout", "10");
        // PG 检索对象落位独立 schema：连接级 search_path，mapper SQL 无需逐处限定
        if (StringUtils.hasText(ds.getSchema())) {
            dataSource.setConnectionInitSql("SET search_path TO " + ds.getSchema() + ", public");
        }
        // 4 分钟一次 SELECT 1 保活（Hikari 3.4.5 无 keepaliveTime），纳入 DisposableBean 生命周期随容器关闭销毁
        ScheduledExecutorService keepalive = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, poolName + "-keepalive");
            thread.setDaemon(true);
            return thread;
        });
        keepaliveExecutors.add(keepalive);
        keepalive.scheduleWithFixedDelay(() -> {
            try (java.sql.Connection connection = dataSource.getConnection()) {
                if (!connection.isValid(2)) {
                    connection.close();
                }
            } catch (Exception failure) {
                // 保活探测失败静默：Hikari 已标坏并重建，下次心跳再验证
            }
        }, 4, 4, TimeUnit.MINUTES);
        return dataSource;
    }

    /**
     * infra PG 专用事务管理器（2.0.0 修正）：starter 自建 DataSource 之前未配套事务
     * 管理器，宿主 @Primary 事务管理器绑定主库——starter 内 @Transactional 落在主库
     * 事务上，PG mapper 全部 autocommit：rebuildProjection 的 DELETE 先提交、
     * set-based INSERT 后被 5s statement_timeout 掐断，投影表被清空无法回滚
     * （2026-08-19 本地启动实测：docRows 58328 → 0）。
     * <p>starter 内所有 @Transactional 显式指定本管理器（bean 名限定注入非 @Primary，
     * 与宿主默认事务管理器互不干扰；同款 ConditionalOnMissingBean 守卫）。</p>
     * <p>DataSource 不用 @Qualifier 参数注入：infrastructureDataSource 已被
     * infrastructureDataSourceCandidateGuard 标记 setAutowireCandidate(false)
     * （防宿主按类型双候选），候选标记连 @Qualifier 也一并屏蔽——与
     * infrastructureSqlSessionFactory 同款按名 getBean 直取（实测教训：@Qualifier
     * 注入报 No qualifying bean of type 'javax.sql.DataSource'）。</p>
     * <p>2.0.218 修正：事务管理器必须绑 <b>MyBatis 实际使用的路由数据源</b>。
     * 此前绑 infrastructureDataSource，而 SqlSessionFactory 用
     * infrastructureRoutingDataSource——Spring 按 DataSource 实例身份绑定连接，
     * 二者不是同一对象，事务内的 mapper 语句因此各自取新连接 autocommit：
     * ①维护事务里的 {@code SET LOCAL statement_timeout=120000} 落在另一条连接且
     * 非事务块内无效（克隆库实测结构保留选择仍按 5s 被杀）；
     * ②快照发布/投影双写的「原子事务」名存实亡，中断后可停在半写状态
     * （克隆库实测统一检索分区反复漂移重建）。路由键在取连接时按线程判定：
     * HTTP 交互线程走 read 池，调度/扫描/维护线程走维护池，与读路径分流口径一致。</p>
     */
    @Bean(TRANSACTION_MANAGER_BEAN)
    @ConditionalOnMissingBean(name = TRANSACTION_MANAGER_BEAN)
    public PlatformTransactionManager infrastructureTransactionManager(BeanFactory beanFactory) {
        DataSource transactionDataSource = beanFactory.containsBean("infrastructureRoutingDataSource")
                ? beanFactory.getBean("infrastructureRoutingDataSource", DataSource.class)
                : beanFactory.getBean(DATASOURCE_BEAN, DataSource.class);
        return new DataSourceTransactionManager(transactionDataSource);
    }

    /**
     * 连接快照发布事务模板（2.0.5 修正）：SnapshotStoreImpl 的发布链路是编程式事务，
     * 历史上注入的是宿主 Boot 自动装配的 TransactionTemplate——它绑定宿主 @Primary
     * （MySQL）事务管理器，PG mapper 语句实际 autocommit：markSnapshotPublished 状态
     * 翻转先提交、随后 rewriteConnectionSearchDocs 被连接级故障打断且无法回滚，快照
     * PUBLISHED 而投影停在上代版本（2026-08-20 20:52 实测：连接列表按
     * origin+snapshot_version 口径命中 0 行）。本模板显式绑 infra PG 管理器，
     * store 侧按名注入（@Qualifier）。
     */
    @Bean(TRANSACTION_TEMPLATE_BEAN)
    @ConditionalOnMissingBean(name = TRANSACTION_TEMPLATE_BEAN)
    public TransactionTemplate infrastructureTransactionTemplate(BeanFactory beanFactory) {
        return new TransactionTemplate(
                beanFactory.getBean(TRANSACTION_MANAGER_BEAN, PlatformTransactionManager.class));
    }

}

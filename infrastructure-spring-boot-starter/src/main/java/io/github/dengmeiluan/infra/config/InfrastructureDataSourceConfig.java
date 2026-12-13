package io.github.dengmeiluan.infra.config;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import javax.sql.DataSource;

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
public class InfrastructureDataSourceConfig {

    static final String DATASOURCE_BEAN = "infrastructureDataSource";

    /** 事务管理器 bean 名（starter 内 @Transactional 显式指定，见类注释）。 */
    public static final String TRANSACTION_MANAGER_BEAN = "infrastructureTransactionManager";

    /** 连接快照发布事务模板 bean 名（发布链路编程式事务显式绑定，见 bean 注释）。 */
    public static final String TRANSACTION_TEMPLATE_BEAN = "infrastructureTransactionTemplate";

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
            // 卡顿期快速失败：交互读宁可在 1.5s 报「取连接超时」，也不在队列里吃满 2s 软预算
            dataSource.setConnectionTimeout(1_500L);
        }
        // 目录检索/扫描写并发不高；池上限保守，PG 实例连接资源留给业务
        dataSource.setMaximumPoolSize(8);
        dataSource.setMinimumIdle(1);
        // 2.0.3 连接韧性（实测教训 2026-08-20）：共享 dev PolarDB 对长连接存在
        // 服务端/中间盒杀连接（同代码 14 小时零错误后，13:50 起匀速 3-8 次/分钟的
        // "I/O error while sending"——借用到已被杀的池内连接/长事务中途被杀，
        // 应用侧表现为检索/维护语句间歇 500；新建连接始终正常，其他团队客户端
        // 同库并连）。maxLifetime 10min 加快陈旧连接换血（默认 30min 在该环境下
        // 过慢）。注意：keepaliveTime 需 HikariCP 4.x，宿主 BOM 锁 3.4.5 不可用
        // （javap 实证无该方法）——连接心跳依赖各宿主升级 Hikari 后自带。
        // 产线同连此库，同款暴露；检索读路径另有连接故障一次重试兜底（Locator 服务）。
        dataSource.setMaxLifetime(600_000L);
        // 检索接口超时预算（规格 D7）：search 2s / stats 5s / list 2s——连接级统一 5s 上限，
        // 防 BM25 退化（索引缺失/冷启动）时检索语句长时间占用连接拖垮池。
        // pgjdbc options 属性透传服务器命令行参数，对所有语句生效（含 facets GROUP BY）。
        //
        // 【部署风险声明（连接池级 timeout 对维护路径同样生效）】本池全部连接的
        // 全部语句受 5s 约束，以下长语句在存量规模（87 万行级）下可能被掐断：
        //   1. rebuildAllBySql（INSERT…SELECT 全量重建逻辑组表，SQL 注释自述可能数分钟）；
        //   2. rebuildProjection（单事务 deleteByOrigin + 87 万行 ON CONFLICT 重灌投影）；
        //   3. Flyway V5 存量回填。
        // 当前取舍：检索防退化优先（读侧接口是常驻路径，维护语句低频）。维护路径超时
        // 依赖幂等重试——rebuild 为全量重灌语义可安全重跑；但 bootstrap 启动对账的
        // 漂移自愈在超时下会失效（对账触发 rebuild → 超时 → 下一轮再触发，投影可能
        // 长期停留旧口径），该风险在此显式声明。
        // follow-up：维护路径改 SET LOCAL statement_timeout 豁免或独立维护数据源
        // （W4 发版前评估）。
        dataSource.addDataSourceProperty("options", "-c statement_timeout=5000");
        // 2.0.9 挂死免疫（实测 2026-08-21 16:3x）：共享 PG 杀连接若为静默丢包（无 RST），
        // 池内连接的原生 socket 读将无限等待——扫描 worker 在结构落库 flush() 内挂死并
        // 持有 persister 监视器，其余 worker 的 collect() 全部阻塞，整条扫描管线停摆
        // （线程转储实证：worker IN_NATIVE 挂死 + 提交者 BLOCKED）。socketTimeout=60s
        // 让挂死读取以异常返回，交给既有的一次重试与池淘汰恢复。
        dataSource.addDataSourceProperty("socketTimeout", "60");
        // 2026-12-07 生产实测：PG 实例挂死（TCP 可连、SSLRequest 永不回包）时，建连阶段
        // 只受上面 60s socketTimeout 看管——启动期 Flyway / pg_search 探针 / LIKE 索引顾问 /
        // 逻辑组自检逐个串行吃满 60s，Infra 重启 8 分钟仍未监听端口（降级设计形同虚设）。
        // 建连（TCP + SSL 协商 + 认证）单独限 10s / TCP 5s，查询期仍由 socketTimeout=60 看管。
        dataSource.addDataSourceProperty("connectTimeout", "5");
        dataSource.addDataSourceProperty("loginTimeout", "10");
        // 1.0.17 修正：不设 stringtype=unspecified——它让可空参数无法推断类型
        // （could not determine data type of parameter 实测）；jsonb 写入改由 mapper 显式 ::jsonb。
        // PG 检索对象落位独立 schema：连接级 search_path，mapper SQL 无需逐处限定
        if (StringUtils.hasText(ds.getSchema())) {
            dataSource.setConnectionInitSql("SET search_path TO " + ds.getSchema() + ", public");
        }
        // 2.0.53 第八轮（实测 2026-08-31 02:57/11:07/11:27）：共享 RDS 间歇掐断空闲连接，
        // projection-query 与扫描 reconcile 吃到断开的池连接即 08006「网络或服务异常」。
        // keepaliveTime 需 HikariCP 4.x 不可用——以 4 分钟一次的 SELECT 1 心跳保活
        // min-idle 连接（掐断阈值实测远大于 4 分钟空闲），守护线程随 JVM 生命周期。
        java.util.concurrent.ScheduledExecutorService keepalive =
                java.util.concurrent.Executors.newSingleThreadScheduledExecutor(runnable -> {
                    Thread thread = new Thread(runnable, "infrastructure-pg-keepalive");
                    thread.setDaemon(true);
                    return thread;
                });
        keepalive.scheduleWithFixedDelay(() -> {
            try (java.sql.Connection connection = dataSource.getConnection()) {
                if (!connection.isValid(2)) {
                    connection.close();
                }
            } catch (Exception failure) {
                // 保活探测失败静默：Hikari 已标坏并重建，下次心跳再验证
            }
        }, 4, 4, java.util.concurrent.TimeUnit.MINUTES);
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

package io.github.dengmeiluan.infra.config;

import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import javax.sql.DataSource;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;

/**
 * 编程式 Flyway 迁移：所有单例就绪后在宿主 DataSource 上执行 starter 自有 schema 迁移。
 * 刻意不注册 org.flywaydb.core.Flyway 为 Bean，避免与宿主 Flyway 自动配置/实例打架。
 * 仅由 {@link InfrastructureSchemaConfig} 在 flyway-core 存在时装配。
 *
 * <p>双版本二进制兼容（jar 条目 + javap 实证）：编译期父 BOM 仲裁 flyway-core 6.4.4，
 * 宿主 quotehub 运行期为 8.5.13。api.configuration.FluentConfiguration 在两版中均存在
 * 且本类用到的配置方法描述符一致；唯独 Flyway.migrate() 返回值 6.x 为 int、8.x 为
 * MigrateResult，描述符不同，故最后一步按名反射调用，避免运行期 NoSuchMethodError。
 */
public class InfrastructureSchemaMigrator implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureSchemaMigrator.class);
    private static final String CLASSPATH_PREFIX = "classpath:";

    private final DataSource dataSource;
    private final InfrastructureProperties properties;

    /**
     * 1.0.17：迁移目标 = starter 独立 PG 数据源（由 InfrastructureSchemaConfig 按名 getBean 传入，
     * 不再跟随宿主 @Primary MySQL）。PG 侧 flyway_schema_history 从零起步（PG 库为全新库）。
     */
    public InfrastructureSchemaMigrator(DataSource dataSource, InfrastructureProperties properties) {
        this.dataSource = dataSource;
        this.properties = properties;
    }

    /**
     * 连接级故障时的后台补跑节奏（2026-11-26 事故硬化）：首轮 60s，其后每 5 分钟，
     * 最多 12 次（约 1 小时）。只对「连不上/被断开」生效——checksum、SQL 语法、扩展
     * 缺失等确定性失败仍立即上抛（跳过只会把问题推迟成运行期怪象）。
     */
    private static final long RETRY_FIRST_DELAY_MILLIS = 60_000L;
    private static final long RETRY_INTERVAL_MILLIS = 5 * 60_000L;
    private static final int RETRY_MAX_ATTEMPTS = 12;

    private final java.util.concurrent.atomic.AtomicBoolean retryScheduled =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /** 测试钩子：把 60s/5min 的补跑节奏压到毫秒级（生产路径不调用）。 */
    private volatile long retryFirstDelayMillis = RETRY_FIRST_DELAY_MILLIS;
    private volatile long retryIntervalMillis = RETRY_INTERVAL_MILLIS;

    void overrideRetryDelaysForTest(long firstMillis, long intervalMillis) {
        this.retryFirstDelayMillis = Math.max(1L, firstMillis);
        this.retryIntervalMillis = Math.max(1L, intervalMillis);
    }

    @Override
    public void afterSingletonsInstantiated() {
        InfrastructureProperties.Flyway flyway = properties.getFlyway();
        if (!flyway.isEnabled()) {
            log.info("[Infrastructure] infrastructure.flyway.enabled=false，schema 迁移跳过");
            return;
        }
        migrateOrDegrade(flyway, 0);
    }

    /**
     * 迁移执行 + 连接级降级。attempt=0 为启动同步轮；连接级失败 → ERROR 留痕、不阻断
     * 启动、起守护线程补跑；其它失败原样上抛（保持既有 fail-fast 语义）。
     */
    private void migrateOrDegrade(InfrastructureProperties.Flyway flyway, int attempt) {
        try {
            runMigration(flyway);
        } catch (RuntimeException failure) {
            if (!InfrastructureConnectivityFailures.isConnectivity(failure)) {
                throw failure;
            }
            log.error("[Infrastructure] schema 迁移因连接级故障暂缓（第 {} 次）：{} —— "
                    + "应用继续启动（降级），后台每 5 分钟重试，数据库恢复后自动补跑。",
                    attempt + 1, failure.getClass().getSimpleName());
            retryMigrationInBackground(flyway, attempt + 1);
        }
    }

    private void retryMigrationInBackground(InfrastructureProperties.Flyway flyway, int attempt) {
        if (attempt > RETRY_MAX_ATTEMPTS || !retryScheduled.compareAndSet(false, true)) {
            if (attempt > RETRY_MAX_ATTEMPTS) {
                log.error("[Infrastructure] schema 迁移重试已达上限（{} 次），放弃；"
                        + "数据库恢复后请重启应用或手工执行迁移。", RETRY_MAX_ATTEMPTS);
            }
            return;
        }
        Thread retry = new Thread(() -> {
            long delay = attempt <= 1 ? retryFirstDelayMillis : retryIntervalMillis;
            try {
                Thread.sleep(delay);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            retryScheduled.set(false);
            if (attempt > RETRY_MAX_ATTEMPTS) {
                return;
            }
            try {
                runMigration(flyway);
                log.info("[Infrastructure] schema 迁移补跑成功（第 {} 次重试）", attempt);
            } catch (RuntimeException failure) {
                if (InfrastructureConnectivityFailures.isConnectivity(failure)) {
                    log.warn("[Infrastructure] schema 迁移补跑仍失败（第 {} 次）：{}",
                            attempt, failure.getClass().getSimpleName());
                    retryMigrationInBackground(flyway, attempt + 1);
                } else {
                    log.error("[Infrastructure] schema 迁移补跑出现非连接级失败，停止重试", failure);
                }
            }
        }, "infra-schema-migrate-retry");
        retry.setDaemon(true);
        retry.start();
    }

    void runMigration(InfrastructureProperties.Flyway flyway) {
        String locations = flyway.getLocations();
        // 预检按「有无脚本」而非「目录是否存在」判定：ClassPathResource.exists() 对打进
        // jar 的目录（无目录条目）返回 false，会把该跑的迁移静默跳过（false-negative）。
        // 仅 classpath:/裸路径形态可做 classpath 扫描预检；filesystem: 等其他形态
        // 直通 Flyway（scripts == null 表示未预检），不误判空脚本。
        Resource[] scripts = precheckMigrationScripts(locations);
        if (scripts != null && scripts.length == 0) {
            // 初始版本可能还没有任何迁移脚本，空目录/目录缺失不视为错误
            log.info("[Infrastructure] 迁移目录 {} 下无 SQL 脚本，schema 迁移跳过", locations);
            return;
        }
        org.flywaydb.core.api.configuration.FluentConfiguration configuration = new FluentConfiguration()
                .dataSource(dataSource)
                .locations(locations)
                .table(flyway.getTable())
                .baselineVersion(flyway.getBaselineVersion())
                .baselineOnMigrate(flyway.isBaselineOnMigrate())
                // outOfOrder=true：独立 history 表（与宿主版本序互不干扰）+ 迁移脚本只增不改
                // （无原地修订），故允许乱序——热修分支版本号可能低于主干已应用版本。
                // ⚠ V19 是首个原地修订判例（2026-11-21 波9）：2.0.109 首发迁移超时炸启动，
                // 带回填版 V19 从未在任何环境成功入 history（产线的 V19 行是事故后手工
                // INSERT、重发前删除）——若未来必须再原地修订已应用脚本，须同步给出
                // history checksum 处置方案（flyway repair 或发布说明），不得静默改文。
                .outOfOrder(true);
        // PG 检索对象落位独立 schema：schemas() 首项即默认 schema（Flyway 8 校验：
        // defaultSchema 必须含于 schemas，故用 schemas 一把设）；空 schema（如 H2 测试基座）
        // 不设，落连接默认 search_path
        String schema = properties.getDatasource().getSchema();
        if (schema != null && !schema.trim().isEmpty()) {
            configuration.schemas(schema.trim());
        }
        Object flywayInstance = configuration.load();
        invokeMigrate(flywayInstance);
        log.info("[Infrastructure] schema 迁移完成，locations={}，table={}，脚本数={}",
                locations, flyway.getTable(),
                scripts == null ? "unprechecked" : String.valueOf(scripts.length));
    }

    /**
     * 脚本数预检（形态分派）：仅当 locations 形如 {@code classpath:} 前缀或不含冒号的
     * 裸路径时，扫 classpath*:&lt;path&gt;/*.sql 统计脚本数；{@code filesystem:}、
     * {@code classpath*:} 等其他形态返回 null，表示不做预检、直通 Flyway。
     */
    static Resource[] precheckMigrationScripts(String locations) {
        String path;
        if (locations.startsWith(CLASSPATH_PREFIX)) {
            path = locations.substring(CLASSPATH_PREFIX.length());
        } else if (locations.indexOf(':') < 0) {
            path = locations;
        } else {
            return null;
        }
        try {
            return new PathMatchingResourcePatternResolver()
                    .getResources("classpath*:" + path + "/*.sql");
        } catch (IOException e) {
            throw new IllegalStateException("[Infrastructure] 迁移脚本扫描失败：" + locations, e);
        }
    }

    /** migrate() 返回值类型跨版本不同（int / MigrateResult），按名反射调用并丢弃返回值。 */
    private void invokeMigrate(Object flywayInstance) {
        try {
            flywayInstance.getClass().getMethod("migrate").invoke(flywayInstance);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            throw new IllegalStateException("[Infrastructure] schema 迁移失败", cause);
        } catch (NoSuchMethodException | IllegalAccessException e) {
            throw new IllegalStateException("[Infrastructure] schema 迁移失败：无法调用 Flyway.migrate()", e);
        }
    }
}

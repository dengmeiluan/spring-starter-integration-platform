package io.github.dengmeiluan.infra.config;

import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.util.Locale;

/**
 * Infra 独立 PG 数据源解析与方言探测器。
 *
 * <p>因为 starter 的 {@code infrastructureRoutingDataSource} 与 {@code infrastructureDataSource}
 * 已被标记为 {@code autowireCandidate=false}（避免与宿主 {@code @Primary} MySQL 冲突），
 * 本工具按 Bean 名显式解析 Infra PG 数据源；仅在无 Infra PG 的纯演示/单元测试宿主中回落唯一宿主 DataSource。</p>
 */
public final class InfrastructureDataSourceResolver {

    public static final String ROUTING_DATASOURCE_BEAN = "infrastructureRoutingDataSource";
    public static final String MAINTENANCE_DATASOURCE_BEAN = InfrastructureDataSourceConfig.DATASOURCE_BEAN;
    public static final String READ_DATASOURCE_BEAN = "infrastructureReadDataSource";

    private InfrastructureDataSourceResolver() {
    }

    public static DataSource resolveInfraDataSource(BeanFactory beanFactory,
                                                    ObjectProvider<DataSource> hostDataSources) {
        DataSource infraDs = getByName(beanFactory, ROUTING_DATASOURCE_BEAN);
        if (infraDs != null) {
            return infraDs;
        }
        infraDs = getByName(beanFactory, MAINTENANCE_DATASOURCE_BEAN);
        if (infraDs != null) {
            return infraDs;
        }
        return hostDataSources == null ? null : hostDataSources.getIfUnique();
    }

    public static DataSource resolveMaintenanceDataSource(BeanFactory beanFactory,
                                                          ObjectProvider<DataSource> hostDataSources) {
        DataSource maintenance = getByName(beanFactory, MAINTENANCE_DATASOURCE_BEAN);
        if (maintenance != null) {
            return maintenance;
        }
        return resolveInfraDataSource(beanFactory, hostDataSources);
    }

    public static boolean isPostgreSql(DataSource dataSource) {
        if (dataSource == null) {
            return false;
        }
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            String product = metaData == null ? null : metaData.getDatabaseProductName();
            return product != null && product.toLowerCase(Locale.ROOT).contains("postgresql");
        } catch (Exception ignored) {
            return false;
        }
    }

    private static DataSource getByName(BeanFactory beanFactory, String beanName) {
        if (beanFactory == null || !beanFactory.containsBean(beanName)) {
            return null;
        }
        try {
            return beanFactory.getBean(beanName, DataSource.class);
        } catch (RuntimeException ignored) {
            return null;
        }
    }
}

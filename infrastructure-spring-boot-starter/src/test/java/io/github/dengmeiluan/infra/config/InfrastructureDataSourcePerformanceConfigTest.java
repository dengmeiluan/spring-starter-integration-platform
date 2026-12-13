package io.github.dengmeiluan.infra.config;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InfrastructureDataSourcePerformanceConfigTest {

    @Test
    void readAndMaintenancePoolsApplyDistinctTimeoutsAndPgPerformanceTuning() throws Exception {
        InfrastructureProperties properties = new InfrastructureProperties();
        properties.getDatasource().setUrl("jdbc:postgresql://127.0.0.1:5432/uat");
        properties.getDatasource().setUsername("ops_root");
        properties.getDatasource().setPassword("dummy");
        properties.getDatasource().setSchema("infra");

        InfrastructureDataSourceConfig config = new InfrastructureDataSourceConfig();
        HikariDataSource maintenance = (HikariDataSource) config.infrastructureDataSource(properties);
        HikariDataSource read = (HikariDataSource) config.infrastructureReadDataSource(properties);
        try {
            assertEquals(8, maintenance.getMaximumPoolSize());
            assertEquals(1, maintenance.getMinimumIdle());
            assertEquals(5_000L, maintenance.getConnectionTimeout());
            assertEquals(240_000L, maintenance.getIdleTimeout());
            assertEquals(600_000L, maintenance.getMaxLifetime());
            assertPgTuning(maintenance.getDataSourceProperties(), "statement_timeout=120000");

            assertEquals(12, read.getMaximumPoolSize());
            assertEquals(2, read.getMinimumIdle());
            assertEquals(1_500L, read.getConnectionTimeout());
            assertEquals(240_000L, read.getIdleTimeout());
            assertEquals(600_000L, read.getMaxLifetime());
            assertPgTuning(read.getDataSourceProperties(), "statement_timeout=5000");

            assertEquals(2, config.activeKeepaliveExecutorCount());
            config.destroy();
            assertEquals(0, config.activeKeepaliveExecutorCount());
        } finally {
            config.destroy();
            read.close();
            maintenance.close();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void resolverPrefersRoutingThenMaintenanceThenHostDataSource() {
        DataSource routing = mock(DataSource.class);
        DataSource maintenance = mock(DataSource.class);
        DataSource host = mock(DataSource.class);

        BeanFactory factoryWithRouting = mock(BeanFactory.class);
        when(factoryWithRouting.containsBean("infrastructureRoutingDataSource")).thenReturn(true);
        when(factoryWithRouting.getBean("infrastructureRoutingDataSource", DataSource.class)).thenReturn(routing);
        ObjectProvider<DataSource> hostProvider = mock(ObjectProvider.class);
        when(hostProvider.getIfUnique()).thenReturn(host);

        assertSame(routing, InfrastructureDataSourceResolver.resolveInfraDataSource(factoryWithRouting, hostProvider));

        BeanFactory factoryWithMaintenance = mock(BeanFactory.class);
        when(factoryWithMaintenance.containsBean("infrastructureRoutingDataSource")).thenReturn(false);
        when(factoryWithMaintenance.containsBean("infrastructureDataSource")).thenReturn(true);
        when(factoryWithMaintenance.getBean("infrastructureDataSource", DataSource.class)).thenReturn(maintenance);

        assertSame(maintenance,
                InfrastructureDataSourceResolver.resolveInfraDataSource(factoryWithMaintenance, hostProvider));

        BeanFactory emptyFactory = mock(BeanFactory.class);
        assertSame(host, InfrastructureDataSourceResolver.resolveInfraDataSource(emptyFactory, hostProvider));
    }

    @Test
    void resolverDetectsPostgreSqlFromDatabaseMetadata() throws Exception {
        DataSource pgDs = mock(DataSource.class);
        Connection pgConn = mock(Connection.class);
        DatabaseMetaData pgMeta = mock(DatabaseMetaData.class);
        when(pgDs.getConnection()).thenReturn(pgConn);
        when(pgConn.getMetaData()).thenReturn(pgMeta);
        when(pgMeta.getDatabaseProductName()).thenReturn("PostgreSQL");

        assertTrue(InfrastructureDataSourceResolver.isPostgreSql(pgDs));

        DataSource h2Ds = mock(DataSource.class);
        Connection h2Conn = mock(Connection.class);
        DatabaseMetaData h2Meta = mock(DatabaseMetaData.class);
        when(h2Ds.getConnection()).thenReturn(h2Conn);
        when(h2Conn.getMetaData()).thenReturn(h2Meta);
        when(h2Meta.getDatabaseProductName()).thenReturn("H2");

        assertFalse(InfrastructureDataSourceResolver.isPostgreSql(h2Ds));
    }

    private static void assertPgTuning(Properties props, String expectedTimeout) {
        String options = props.getProperty("options");
        assertTrue(options != null && options.contains(expectedTimeout),
                "Expected options containing " + expectedTimeout + " but got: " + options);
        assertEquals("true", props.getProperty("reWriteBatchedInserts"));
        assertEquals("3", props.getProperty("prepareThreshold"));
        assertEquals("256", props.getProperty("preparedStatementCacheQueries"));
        assertEquals("16", props.getProperty("preparedStatementCacheSizeMiB"));
        assertEquals("true", props.getProperty("tcpKeepAlive"));
    }
}

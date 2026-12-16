package io.github.dengmeiluan.infra.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanFactory;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InfrastructureReadPoolWarmupTest {

    private static BeanFactory factory(DataSource dataSource) {
        BeanFactory factory = mock(BeanFactory.class);
        when(factory.containsBean(InfrastructureReadPoolWarmup.READ_DATASOURCE_BEAN))
                .thenReturn(dataSource != null);
        when(factory.getBean(eq(InfrastructureReadPoolWarmup.READ_DATASOURCE_BEAN),
                eq(DataSource.class))).thenReturn(dataSource);
        return factory;
    }

    @Test
    void warmsTheReadPoolByBorrowingOneConnection() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.execute(anyString())).thenReturn(true);

        new InfrastructureReadPoolWarmup(factory(dataSource), 0L, 3).warm();

        verify(dataSource, times(1)).getConnection();
        verify(statement).execute("select 1");
    }

    @Test
    void retriesTransientFailuresWithoutEscaping() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(dataSource.getConnection())
                .thenThrow(new SQLException("cold start hiccup"))
                .thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.execute(anyString())).thenReturn(true);

        new InfrastructureReadPoolWarmup(factory(dataSource), 0L, 2).warm();

        verify(dataSource, times(2)).getConnection();
    }

    @Test
    void missingReadPoolIsANoOpRatherThanAFailure() {
        // 未启用路由双池（无 datasource.url 场景）时按名查不到 bean：静默跳过。
        new InfrastructureReadPoolWarmup(factory(null), 0L, 3).warm();
    }

    @Test
    void allAttemptsFailingStillDoesNotThrow() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenThrow(new SQLException("down"));

        new InfrastructureReadPoolWarmup(factory(dataSource), 0L, 2).warm();

        verify(dataSource, times(2)).getConnection();
    }
}

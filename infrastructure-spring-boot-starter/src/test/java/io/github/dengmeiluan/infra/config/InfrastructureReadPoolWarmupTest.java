package io.github.dengmeiluan.infra.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InfrastructureReadPoolWarmupTest {

    private static ObjectProvider<DataSource> provider(DataSource dataSource) {
        @SuppressWarnings("unchecked")
        ObjectProvider<DataSource> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(dataSource);
        return provider;
    }

    @Test
    void warmsTheReadPoolByBorrowingOneConnection() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.execute(anyString())).thenReturn(true);

        new InfrastructureReadPoolWarmup(provider(dataSource), 0L, 3).warm();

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

        // warm() 是包级可见的纯函数入口：失败重试后成功，且不向调用方抛。
        new InfrastructureReadPoolWarmup(provider(dataSource), 0L, 2).warm();

        verify(dataSource, times(2)).getConnection();
    }

    @Test
    void missingReadPoolIsANoOpRatherThanAFailure() {
        new InfrastructureReadPoolWarmup(provider(null), 0L, 3).warm();
    }

    @Test
    void allAttemptsFailingStillDoesNotThrow() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenThrow(new SQLException("down"));

        new InfrastructureReadPoolWarmup(provider(dataSource), 0L, 2).warm();

        verify(dataSource, times(2)).getConnection();
    }
}

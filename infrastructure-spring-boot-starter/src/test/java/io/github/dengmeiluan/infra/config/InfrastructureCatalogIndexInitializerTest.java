package io.github.dengmeiluan.infra.config;

import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 索引在线初始化（2.0.173）：性能优化绝不拦启动——索引构建失败只告警；
 * 数据源缺失属于装配错误，构造期拒绝。
 */
class InfrastructureCatalogIndexInitializerTest {

    @Test
    void indexFailuresAreSwallowedNotFatal() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenThrow(new SQLException("db down"));
        InfrastructureCatalogIndexInitializer initializer =
                new InfrastructureCatalogIndexInitializer(dataSource);
        assertDoesNotThrow(new org.junit.jupiter.api.function.Executable() {
            @Override
            public void execute() {
                initializer.ensureIndexes();
            }
        });
        verify(dataSource, times(2)).getConnection();
    }

    @Test
    void missingDataSourceIsAConfigurationError() {
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureCatalogIndexInitializer(null));
    }
}
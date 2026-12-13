package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DatabaseTableMetadataDialectsTest {

    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");
    private static SourceLocator locator(InfrastructureProductType product) {
        return new SourceLocator(
                "conn-db", "sk-db", "cn-shanghai", "db-1", "db-qa",
                "ns-qa", "qa", "DEFAULT_GROUP", "db_conn.properties",
                "properties", "DATABASE", product.name());
    }

    @SuppressWarnings("unchecked")
    private static InfrastructureDatabaseResourceScanner scanner(
            InfrastructureProductType product,
            Map<String, String[][]> queryResults) {
        Map<String, String> safe = new LinkedHashMap<>();
        safe.put("url", "jdbc:mock://127.0.0.1:3306/app");
        safe.put("username", "ro_user");
        ResolvedInfrastructureConnection resolved = new ResolvedInfrastructureConnection(
                locator(product), "db-qa", "jdbc:mock://127.0.0.1:3306/app", "ro_user",
                SecretState.AVAILABLE, "SUCCESS", null, safe,
                Collections.singletonMap("password", "pw"), Collections.emptyMap());
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        when(resolver.withResolvedConnection(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(inv -> ((Function<ResolvedInfrastructureConnection, Object>) inv.getArgument(1))
                        .apply(resolved));
        Connection fakeConnection = (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("prepareStatement".equals(name)) {
                        String sql = String.valueOf(args[0]);
                        return fakePreparedStatement(matchRows(sql, queryResults));
                    }
                    if ("createStatement".equals(name)) {
                        return fakeStatement(queryResults);
                    }
                    if ("setReadOnly".equals(name) || "close".equals(name)) {
                        return null;
                    }
                    if ("isClosed".equals(name)) {
                        return Boolean.FALSE;
                    }
                    return null;
                });
        InfrastructureDatabaseResourceScanner.ConnectionFactory factory =
                (url, user, pwd) -> fakeConnection;
        return new InfrastructureDatabaseResourceScanner(
                resolver,
                mock(AliyunCloudInventoryGateway.class),
                mock(InfrastructureResourcePolicy.class),
                Collections.emptyList(),
                factory,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static String[][] matchRows(String sql, Map<String, String[][]> queryResults) {
        for (Map.Entry<String, String[][]> entry : queryResults.entrySet()) {
            if (sql.contains(entry.getKey())) {
                return entry.getValue();
            }
        }
        return new String[0][];
    }

    private static PreparedStatement fakePreparedStatement(final String[][] data) {
        return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> {
                    if ("executeQuery".equals(method.getName())) {
                        return fakeResultSet(data);
                    }
                    if ("isClosed".equals(method.getName())) {
                        return Boolean.FALSE;
                    }
                    return null;
                });
    }

    private static Statement fakeStatement(final Map<String, String[][]> queryResults) {
        return (Statement) Proxy.newProxyInstance(
                Statement.class.getClassLoader(),
                new Class<?>[]{Statement.class},
                (proxy, method, args) -> {
                    if ("executeQuery".equals(method.getName())) {
                        return fakeResultSet(matchRows(String.valueOf(args[0]), queryResults));
                    }
                    if ("isClosed".equals(method.getName())) {
                        return Boolean.FALSE;
                    }
                    return null;
                });
    }

    private static ResultSet fakeResultSet(final String[][] data) {
        final AtomicInteger cursor = new AtomicInteger(-1);
        return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("next".equals(name)) {
                        return Boolean.valueOf(cursor.incrementAndGet() < data.length);
                    }
                    if ("getString".equals(name)) {
                        int col = ((Number) args[0]).intValue() - 1;
                        String[] row = data[cursor.get()];
                        if (col < 0 || col >= row.length) {
                            throw new SQLException("column out of range: " + (col + 1));
                        }
                        return row[col];
                    }
                    if ("getTimestamp".equals(name)) {
                        int col = ((Number) args[0]).intValue() - 1;
                        String[] row = data[cursor.get()];
                        if (col < 0 || col >= row.length || row[col] == null) {
                            return null;
                        }
                        return Timestamp.from(Instant.parse(row[col]));
                    }
                    return null;
                });
    }

    private static InfrastructureSource source(InfrastructureProductType product) {
        InfrastructureSource raw = InfrastructureSource.builder()
                .sourceKey(null)
                .providerType(InfrastructureProviderType.NACOS)
                .environment("qa")
                .regionId("cn-shanghai")
                .productType(product)
                .registrationAlias("db-qa")
                .instanceId("db-1")
                .instanceName("db-qa")
                .namespaceId("ns-qa")
                .namespaceName("qa")
                .group("DEFAULT_GROUP")
                .dataId("db_conn.properties")
                .connectionLocator(locator(product))
                .safeAttributes(Collections.emptyMap())
                .build();
        String computed = new io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory()
                .sourceKey(raw);
        return InfrastructureSource.builder()
                .sourceKey(computed)
                .providerType(raw.getProviderType())
                .environment(raw.getEnvironment())
                .regionId(raw.getRegionId())
                .productType(raw.getProductType())
                .registrationAlias(raw.getRegistrationAlias())
                .instanceId(raw.getInstanceId())
                .instanceName(raw.getInstanceName())
                .namespaceId(raw.getNamespaceId())
                .namespaceName(raw.getNamespaceName())
                .group(raw.getGroup())
                .dataId(raw.getDataId())
                .connectionLocator(raw.getConnectionLocator())
                .safeAttributes(raw.getSafeAttributes())
                .build();
    }

    private static InfrastructureVerificationTarget target(
            InfrastructureProductType product, String schema, String table) {
        return InfrastructureVerificationTarget.builder()
                .resourceKey(String.join("", Collections.nCopies(64, "a")))
                .productType(product)
                .resourceType(InfrastructureResourceType.TABLE)
                .parentPath(schema)
                .resourceName(table)
                .build();
    }

    @Test
    void mysqlTableMetadataIncludesDataIndexAndTotalStorageBytes() {
        Map<String, String[][]> queries = new LinkedHashMap<>();
        queries.put("FROM information_schema.columns", new String[][]{
                {"1", "id", "bigint", null, "19", "0", "NO", "auto_increment", "", "主键", null}
        });
        queries.put("FROM information_schema.statistics", new String[][]{
                {"PRIMARY", "0", "1", "id", null}
        });
        queries.put("t.data_length, t.index_length", new String[][]{
                {"50000", null, "16384000", "4096000"}
        });
        queries.put("SELECT table_comment", new String[][]{{"订单表"}});

        InfrastructureTableMetadataVO meta = scanner(InfrastructureProductType.MYSQL, queries)
                .tableMetadata(source(InfrastructureProductType.MYSQL),
                        target(InfrastructureProductType.MYSQL, "app", "orders"));

        assertEquals(Long.valueOf(50000L), meta.getEstimatedRows());
        assertEquals(Long.valueOf(16384000L), meta.getDataBytes());
        assertEquals(Long.valueOf(4096000L), meta.getIndexBytes());
        assertEquals(Long.valueOf(20480000L), meta.getTotalBytes());
    }

    @Test
    void oracleTableMetadataReadsAllTabColumnsIndexesAndStorage() {
        Map<String, String[][]> queries = new LinkedHashMap<>();
        queries.put("FROM all_tab_comments", new String[][]{{"Oracle 订单表"}});
        queries.put("FROM all_tab_columns", new String[][]{
                {"1", "ORDER_ID", "NUMBER", null, "19", "0", "N", "NO", "YES", "主键", null},
                {"2", "AMOUNT", "NUMBER", null, "12", "2", "Y", "NO", "NO", "金额", "0"}
        });
        queries.put("FROM all_indexes", new String[][]{
                {"PK_ORDERS", "true", "true", "1", "ORDER_ID"}
        });
        queries.put("FROM all_tables", new String[][]{
                {"8800", "2026-12-06T12:00:00Z", "655360"}
        });

        InfrastructureTableMetadataVO meta = scanner(InfrastructureProductType.ORACLE, queries)
                .tableMetadata(source(InfrastructureProductType.ORACLE),
                        target(InfrastructureProductType.ORACLE, "TRADE", "ORDERS"));

        assertEquals("Oracle 订单表", meta.getTableComment());
        assertEquals(2, meta.getColumns().size());
        assertEquals("ORDER_ID", meta.getColumns().get(0).getName());
        assertEquals(Integer.valueOf(1), meta.getColumns().get(0).getPrimaryKeyPosition());
        assertEquals(1, meta.getIndexes().size());
        assertEquals(Long.valueOf(8800L), meta.getEstimatedRows());
        assertEquals("ALL_TABLES.NUM_ROWS", meta.getEstimatedRowsSource());
        assertEquals(Long.valueOf(655360L), meta.getTotalBytes());
    }

    @Test
    void postgresTableMetadataIncludesRelationIndexAndTotalSizeBytes() {
        Map<String, String[][]> queries = new LinkedHashMap<>();
        queries.put("c.relkind IN ('v', 'm')", new String[0][]);
        queries.put("FROM pg_catalog.pg_class table_class", new String[][]{{"PG 订单表"}});
        queries.put("FROM information_schema.columns columns", new String[][]{
                {"1", "id", "int8", null, "64", "0", "NO", "NEVER", "ALWAYS", "主键", null}
        });
        queries.put("FROM pg_catalog.pg_index index_meta", new String[][]{
                {"orders_pkey", "true", "true", "1", "id"}
        });
        queries.put("pg_total_relation_size(c.oid)", new String[][]{
                {"92000", "2026-12-06T12:00:00Z", "8388608", "2097152", "10551296"}
        });

        InfrastructureTableMetadataVO meta = scanner(InfrastructureProductType.POSTGRESQL, queries)
                .tableMetadata(source(InfrastructureProductType.POSTGRESQL),
                        target(InfrastructureProductType.POSTGRESQL, "public", "orders"));

        assertEquals(Long.valueOf(92000L), meta.getEstimatedRows());
        assertEquals("pg_class.reltuples", meta.getEstimatedRowsSource());
        assertEquals(Long.valueOf(8388608L), meta.getDataBytes());
        assertEquals(Long.valueOf(2097152L), meta.getIndexBytes());
        assertEquals(Long.valueOf(10551296L), meta.getTotalBytes());
    }

    @Test
    void sqlServerTableMetadataReadsColumnsIndexesAndPartitionStats() {
        Map<String, String[][]> queries = new LinkedHashMap<>();
        queries.put("AND ep.minor_id = 0", new String[][]{{"SQLServer 账户表"}});
        queries.put("FROM INFORMATION_SCHEMA.COLUMNS", new String[][]{
                {"1", "acct_id", "bigint", null, "19", "0", "NO", "", "IDENTITY", "账户ID", null},
                {"2", "acct_code", "nvarchar", "64", null, null, "NO", "", "", "编码", null}
        });
        queries.put("FROM sys.indexes", new String[][]{
                {"PK_ACCOUNTS", "true", "true", "1", "acct_id"},
                {"IX_ACCOUNTS_CODE", "false", "true", "1", "acct_code"}
        });
        queries.put("FROM sys.dm_db_partition_stats", new String[][]{
                {"12345", "1048576", "262144", "1310720"}
        });

        InfrastructureTableMetadataVO meta = scanner(InfrastructureProductType.SQLSERVER, queries)
                .tableMetadata(source(InfrastructureProductType.SQLSERVER),
                        target(InfrastructureProductType.SQLSERVER, "dbo", "accounts"));

        assertEquals("SQLServer 账户表", meta.getTableComment());
        assertEquals(2, meta.getColumns().size());
        assertTrue(meta.getColumns().get(0).isAutoIncrement());
        assertEquals(2, meta.getIndexes().size());
        assertEquals(Long.valueOf(12345L), meta.getEstimatedRows());
        assertEquals("sys.dm_db_partition_stats", meta.getEstimatedRowsSource());
        assertEquals(Long.valueOf(1048576L), meta.getDataBytes());
        assertEquals(Long.valueOf(262144L), meta.getIndexBytes());
        assertEquals(Long.valueOf(1310720L), meta.getTotalBytes());
    }

    @Test
    void cancellableConnectionCancelsRunningJdbcStatementWhenTokenCancelled() throws Exception {
        Connection rawConn = mock(Connection.class);
        PreparedStatement rawStmt = mock(PreparedStatement.class);
        when(rawConn.prepareStatement("SELECT 1")).thenReturn(rawStmt);

        CountDownLatch inQuery = new CountDownLatch(1);
        CountDownLatch releaseQuery = new CountDownLatch(1);
        AtomicBoolean statementCancelled = new AtomicBoolean(false);
        when(rawStmt.executeQuery()).thenAnswer(invocation -> {
            inQuery.countDown();
            releaseQuery.await(2, TimeUnit.SECONDS);
            return mock(ResultSet.class);
        });
        org.mockito.Mockito.doAnswer(invocation -> {
            statementCancelled.set(true);
            releaseQuery.countDown();
            return null;
        }).when(rawStmt).cancel();

        Connection wrapped = InfrastructureDatabaseResourceScanner.wrapCancellableConnection(rawConn, 30);
        InfrastructureCancelContext.CancelToken token =
                InfrastructureCancelContext.create("jdbc-cancel-test", 5_000L);

        Thread worker = new Thread(() -> {
            try (InfrastructureCancelContext.Scope scope = InfrastructureCancelContext.enter(token)) {
                try (PreparedStatement ps = wrapped.prepareStatement("SELECT 1")) {
                    ps.executeQuery();
                }
            } catch (Exception ignored) {
                // expected on cancel
            }
        });
        worker.start();
        assertTrue(inQuery.await(2, TimeUnit.SECONDS));
        token.cancel("client cancelled query");
        worker.join(2_000L);

        assertTrue(statementCancelled.get(), "取消上下文必须真正回调底层 JDBC Statement.cancel()");
        verify(rawStmt).setQueryTimeout(org.mockito.ArgumentMatchers.intThat(s -> s >= 1 && s <= 6));
    }
}

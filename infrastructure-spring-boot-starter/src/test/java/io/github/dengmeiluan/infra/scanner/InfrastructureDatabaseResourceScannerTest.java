package io.github.dengmeiluan.infra.scanner;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanBatch;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureShardPattern;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationResult;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.catalog.SafeResourceAttributeValidator;
import io.github.dengmeiluan.infra.catalog.ScannedInfrastructureResource;
import io.github.dengmeiluan.infra.model.PermissionProofFact;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import io.github.dengmeiluan.infra.security.InfrastructurePermissionProofService;
import io.github.dengmeiluan.infra.security.ReadOnlyCredentialVerifier;
import io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InfrastructureDatabaseResourceScannerTest {

    /** LEVEL-GUARD：捕获前的 logger 级别，供 teardown 还原（字段而非局部——teardown 在别的作用域）。 */
    private ch.qos.logback.classic.Level __prevLevel;
    private static final Instant NOW = Instant.parse("2026-07-23T00:00:00Z");

    @Test
    void scannedResourceDefaultsLogicalMetadataToPhysicalIdentity() {
        ScannedInfrastructureResource physical = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.TABLE)
                .resourceName("orders")
                .parentPath("app")
                .safeAttributes(Collections.emptyMap())
                .build();
        ScannedInfrastructureResource shard = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.TABLE)
                .resourceName("orders_00")
                .parentPath("app")
                .logicalResourceName("orders")
                .structureFingerprint(String.join("", Collections.nCopies(64, "a")))
                .shardPattern(InfrastructureShardPattern.NUMERIC_SLOT)
                .safeAttributes(Collections.emptyMap())
                .build();

        assertEquals("orders", physical.getLogicalResourceName());
        assertEquals(null, physical.getStructureFingerprint());
        assertEquals(InfrastructureShardPattern.PHYSICAL_ONLY, physical.getShardPattern());
        assertEquals("orders", shard.getLogicalResourceName());
        assertEquals(InfrastructureShardPattern.NUMERIC_SLOT, shard.getShardPattern());
    }

    @Test
    void mysqlScanBuildsFingerprintsAndConfirmsOnlyMultiMemberShardFamilies()
            throws Exception {
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement tables = mock(Statement.class);
        Statement meta = mock(Statement.class);
        Statement columns = mock(Statement.class);
        Statement indexes = mock(Statement.class);
        when(connection.createStatement()).thenReturn(tables, meta, columns, indexes);
        ResultSet tableRows = rows(new String[][]{
                        {"app", "orders_00"},
                        {"app", "orders_01"},
                        {"app", "orders_02"},
                        {"app", "users"}
                });
        ResultSet columnRows = rows(new String[][]{
                        {"app", "orders_00", "1", "id", "bigint", null, "19", "0", "NO", "auto_increment", ""},
                        {"app", "orders_01", "1", "id", "BIGINT", null, "19", "0", "NO", "auto_increment", ""},
                        {"app", "orders_02", "1", "id", "varchar", "32", null, null, "NO", "", ""},
                        {"app", "users", "1", "id", "bigint", null, "19", "0", "NO", "auto_increment", ""}
                });
        ResultSet indexRows = rows(new String[][]{
                        {"app", "orders_00", "PRIMARY", "0", "1", "id", null},
                        {"app", "orders_01", "PRIMARY", "0", "1", "id", null},
                        {"app", "orders_02", "PRIMARY", "0", "1", "id", null},
                        {"app", "users", "PRIMARY", "0", "1", "id", null}
                });
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL)).thenReturn(tableRows);
        when(columns.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL)).thenReturn(columnRows);
        when(indexes.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_INDEXES_SQL)).thenReturn(indexRows);
        resolver.resolved = resolved(
                mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);
        List<InfrastructureScanProgress> progress = new ArrayList<>();

        InfrastructureScanBatch batch = scanner.scan(
                mysqlSource(), Collections.singleton(InfrastructureResourceType.TABLE),
                progress::add);

        ScannedInfrastructureResource orders00 = resource(batch, "orders_00");
        ScannedInfrastructureResource orders01 = resource(batch, "orders_01");
        ScannedInfrastructureResource orders02 = resource(batch, "orders_02");
        ScannedInfrastructureResource users = resource(batch, "users");
        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals("orders", orders00.getLogicalResourceName());
        assertEquals("orders", orders01.getLogicalResourceName());
        assertEquals("orders", orders02.getLogicalResourceName());
        assertEquals(InfrastructureShardPattern.NUMERIC_SLOT, orders00.getShardPattern());
        assertEquals(orders00.getStructureFingerprint(), orders01.getStructureFingerprint());
        assertNotEquals(orders00.getStructureFingerprint(), orders02.getStructureFingerprint());
        assertEquals("users", users.getLogicalResourceName());
        assertEquals(InfrastructureShardPattern.PHYSICAL_ONLY, users.getShardPattern());
        verify(tables).executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL);
        verify(columns).executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL);
        verify(indexes).executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_INDEXES_SQL);
        assertEquals(Arrays.asList(
                        "READ_TABLES:RUNNING:0/0",
                        "READ_TABLES:COMPLETED:4/4",
                        "READ_COLUMNS:RUNNING:0/4",
                        "READ_COLUMNS:COMPLETED:4/4",
                        "READ_INDEXES:RUNNING:0/4",
                        "READ_INDEXES:COMPLETED:4/4",
                        "BUILD_FINGERPRINTS:RUNNING:0/4",
                        "BUILD_FINGERPRINTS:COMPLETED:4/4"),
                progress.stream()
                        .map(event -> event.getStage() + ":" + event.getStatus()
                                + ":" + event.getProcessedResources()
                                + "/" + event.getTotalResources())
                        .collect(java.util.stream.Collectors.toList()));
    }

    @Test
    void mysqlStructureEnumerationIsSkippedWhenTableCountExceedsLimit() throws Exception {
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement tables = mock(Statement.class);
        Statement meta = mock(Statement.class);
        when(connection.createStatement()).thenReturn(tables, meta);
        ResultSet tableRows = rows(new String[][]{
                {"app", "orders_00"},
                {"app", "orders_01"},
                {"app", "orders_02"}
        });
        ResultSet metaRows = rows(new String[][]{});
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL))
                .thenReturn(tableRows);
        when(meta.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_META_SQL))
                .thenReturn(metaRows);
        resolver.resolved = resolved(
                mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection, null,
                new InMemoryStructureSignatureStore(), Clock.fixed(NOW, ZoneOffset.UTC), 1800, 2);
        List<InfrastructureScanProgress> progress = new ArrayList<>();

        InfrastructureScanBatch batch = scanner.scan(
                mysqlSource(), Collections.singleton(InfrastructureResourceType.TABLE),
                progress::add);

        assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus(),
                "超限大源必须标记 PARTIAL，且不得触发存量表失活");
        assertEquals(3, batch.getResources().size(), "instance + 前两张表");
        assertNull(resource(batch, "orders_00").getStructureFingerprint());
        assertNull(resource(batch, "orders_01").getStructureFingerprint());
        assertTrue(progress.stream().anyMatch(event ->
                        "READ_STRUCTURE".equals(event.getStage())
                                && "SKIPPED_OVERSIZE".equals(event.getStatus())),
                "超限大源必须显式报告结构枚举跳过");
        // 只允许表清单 + meta 两条 Statement；列/索引枚举不得再向大源发起。
        verify(connection, times(2)).createStatement();
    }

    @Test
    void mysqlOversizeCapWinsOverMatchingStructureCache() throws Exception {
        // 2026-12-01 生产复现：结构签名命中缓存时，旧实现直接物化全部 7918 张表，
        // 绕过单源限额再次 OOM。这里先正常扫一遍建立缓存，再用限额 2 的扫描器验证
        // 「缓存命中」也不能绕过截断。
        InMemoryStructureSignatureStore store = new InMemoryStructureSignatureStore();
        Connection warm = mock(Connection.class);
        Statement warmTables = mock(Statement.class);
        Statement warmMeta = mock(Statement.class);
        Statement warmColumns = mock(Statement.class);
        Statement warmIndexes = mock(Statement.class);
        when(warm.createStatement()).thenReturn(warmTables, warmMeta, warmColumns, warmIndexes);
        ResultSet warmTableRows = rows(new String[][]{
                {"app", "orders_00"}, {"app", "orders_01"}, {"app", "orders_02"}});
        ResultSet warmMetaRows = rows(new String[][]{});
        ResultSet warmColumnRows = rows(new String[][]{});
        ResultSet warmIndexRows = rows(new String[][]{});
        when(warmTables.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL))
                .thenReturn(warmTableRows);
        when(warmMeta.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_META_SQL))
                .thenReturn(warmMetaRows);
        when(warmColumns.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL))
                .thenReturn(warmColumnRows);
        when(warmIndexes.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_INDEXES_SQL))
                .thenReturn(warmIndexRows);
        RecordingResolver resolver = new RecordingResolver();
        resolver.resolved = resolved(
                mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        scanner(resolver, mock(AliyunCloudInventoryGateway.class), new NoopVerifier(),
                warm, null, store, Clock.fixed(NOW, ZoneOffset.UTC), 1800, 10)
                .scan(mysqlSource(), Collections.singleton(InfrastructureResourceType.TABLE));

        Connection capped = mock(Connection.class);
        Statement cappedTables = mock(Statement.class);
        Statement cappedMeta = mock(Statement.class);
        when(capped.createStatement()).thenReturn(cappedTables, cappedMeta);
        ResultSet cappedTableRows = rows(new String[][]{
                {"app", "orders_00"}, {"app", "orders_01"}, {"app", "orders_02"}});
        ResultSet cappedMetaRows = rows(new String[][]{});
        when(cappedTables.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL))
                .thenReturn(cappedTableRows);
        when(cappedMeta.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_META_SQL))
                .thenReturn(cappedMetaRows);

        InfrastructureScanBatch batch = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), capped, null, store, Clock.fixed(NOW, ZoneOffset.UTC), 1800, 2)
                .scan(mysqlSource(), Collections.singleton(InfrastructureResourceType.TABLE));

        assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        assertEquals(3, batch.getResources().size(), "instance + 前两张表（缓存命中也不得全量物化）");
        verify(capped, times(2)).createStatement();
    }

    @Test
    void mysqlTableMetadataUsesBoundExactTableQueriesAndReturnsOrderedSafeFields()
            throws Exception {
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        PreparedStatement columns = mock(PreparedStatement.class);
        PreparedStatement viewColumns = mock(PreparedStatement.class);
        PreparedStatement indexes = mock(PreparedStatement.class);
        PreparedStatement comment = mock(PreparedStatement.class);
        // v3.3 行数估算：statistics 目录一条 SELECT（与业务表 COUNT 无关）
        PreparedStatement rowEstimate = mock(PreparedStatement.class);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_COLUMNS_SQL))
                .thenReturn(columns);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_INDEXES_SQL))
                .thenReturn(indexes);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_COMMENT_SQL))
                .thenReturn(comment);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_ROW_ESTIMATE_SQL))
                .thenReturn(rowEstimate);
        // 先把 ResultSet 建出来再 stub（嵌套 stubbing 会触发 Mockito UnfinishedStubbing）
        ResultSet estimateRows = rows(new String[][]{{"48213", null}});
        when(rowEstimate.executeQuery()).thenReturn(estimateRows);
        ResultSet commentRows = rows(new String[][]{
                {"  \u8ba2\u5355\u4e3b\u8868\n"}
        });
        when(comment.executeQuery()).thenReturn(commentRows);
        ResultSet columnRows = rows(new String[][]{
                {"1", "id", "bigint", null, "19", "0", "NO", "auto_increment", "", "\u4e3b\u952e", "NULL"},
                {"2", "tenant_id", "varchar", "32", null, null, "NO", "", "", null, "NULL"},
                {"3", "created_at", "timestamp", null, null, null, "YES", "", "", "  ", "NULL"}
        });
        ResultSet indexRows = rows(new String[][]{
                {"PRIMARY", "0", "1", "id", null},
                {"idx_tenant_created", "1", "1", "tenant_id", "12"},
                {"idx_tenant_created", "1", "2", "created_at", null}
        });
        when(columns.executeQuery()).thenReturn(columnRows);
        when(indexes.executeQuery()).thenReturn(indexRows);
        resolver.resolved = resolved(
                mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey(String.join("", Collections.nCopies(64, "a")))
                .productType(InfrastructureProductType.MYSQL)
                .resourceType(InfrastructureResourceType.TABLE)
                .resourceName("orders_00")
                .parentPath("app")
                .build();

        InfrastructureTableMetadataVO metadata = scanner.tableMetadata(mysqlSource(), target);

        assertEquals("orders_00", metadata.getPhysicalResourceName());
        assertEquals("id", metadata.getColumns().get(0).getName());
        assertEquals(Integer.valueOf(1),
                metadata.getColumns().get(0).getPrimaryKeyPosition());
        assertEquals(Arrays.asList("tenant_id", "created_at"),
                metadata.getIndexes().get(1).getColumns());
        assertEquals(Arrays.asList(Integer.valueOf(12), null),
                metadata.getIndexes().get(1).getPrefixLengths());
        verify(columns).setString(1, "app");
        verify(columns).setString(2, "orders_00");
        verify(indexes).setString(1, "app");
        verify(indexes).setString(2, "orders_00");
        assertEquals("\u8ba2\u5355\u4e3b\u8868", metadata.getTableComment());
        assertEquals("\u4e3b\u952e", metadata.getColumns().get(0).getComment());
        assertNull(metadata.getColumns().get(1).getComment());
        assertNull(metadata.getColumns().get(2).getComment());
        verify(comment).setString(1, "app");
        verify(comment).setString(2, "orders_00");
        // v3.3：数据量估算必须来自 statistics 目录并原样透出（用户问「预估数据量多少」）
        assertEquals(Long.valueOf(48213L), metadata.getEstimatedRows());
        assertEquals("information_schema.tables.TABLE_ROWS", metadata.getEstimatedRowsSource());
        verify(rowEstimate).setString(1, "app");
        verify(rowEstimate).setString(2, "orders_00");
    }

    @Test
    void tableMetadataRowEstimateStaysNullWhenStatisticsUnavailable() throws Exception {
        // 负控：统计不可得（无权限/视图/未 ANALYZE）必须留白 null，**不得伪填 0**——
        // 把未知当 0 会让 agent 回答「这张表是空的」，比不回答更坏。
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        PreparedStatement columns = mock(PreparedStatement.class);
        PreparedStatement indexes = mock(PreparedStatement.class);
        PreparedStatement comment = mock(PreparedStatement.class);
        PreparedStatement rowEstimate = mock(PreparedStatement.class);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_COLUMNS_SQL))
                .thenReturn(columns);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_INDEXES_SQL))
                .thenReturn(indexes);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_COMMENT_SQL))
                .thenReturn(comment);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_ROW_ESTIMATE_SQL))
                .thenReturn(rowEstimate);
        ResultSet commentRows = rows(new String[][]{{null}});
        ResultSet columnRows = rows(new String[][]{
                {"1", "id", "bigint", null, "19", "0", "NO", "auto_increment", "", null, "NULL"}
        });
        ResultSet indexRows = rows(new String[][]{{"PRIMARY", "0", "1", "id", null}});
        when(comment.executeQuery()).thenReturn(commentRows);
        when(columns.executeQuery()).thenReturn(columnRows);
        when(indexes.executeQuery()).thenReturn(indexRows);
        when(rowEstimate.executeQuery()).thenThrow(new java.sql.SQLException("denied"));
        resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class), new NoopVerifier(), connection);
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey(String.join("", Collections.nCopies(64, "a")))
                .productType(InfrastructureProductType.MYSQL)
                .resourceType(InfrastructureResourceType.TABLE)
                .resourceName("orders_00")
                .parentPath("app")
                .build();

        InfrastructureTableMetadataVO metadata = scanner.tableMetadata(mysqlSource(), target);

        assertNull(metadata.getEstimatedRows(), "统计不可得必须 null，不得伪填 0");
        assertNull(metadata.getEstimatedRowsSource());
        assertEquals("id", metadata.getColumns().get(0).getName(),
                "行数估算失败不得连坐列/索引/DDL 主链");
    }

    @Test
    void mysqlTableMetadataCarriesShowCreateDdlVerbatim() throws Exception {
        // 1.0.5 DDL 波次：MySQL 系 SHOW CREATE TABLE 直通——反引号包裹 schema.table，
        // 结果集第二列为完整 DDL（列/索引/自增/分区/外键/注释全含，Navicat 同数据源）
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        PreparedStatement columns = mock(PreparedStatement.class);
        PreparedStatement viewColumns = mock(PreparedStatement.class);
        PreparedStatement indexes = mock(PreparedStatement.class);
        PreparedStatement comment = mock(PreparedStatement.class);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_COLUMNS_SQL))
                .thenReturn(columns);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_INDEXES_SQL))
                .thenReturn(indexes);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_COMMENT_SQL))
                .thenReturn(comment);
        ResultSet columnRows = rows(new String[][]{
                {"1", "id", "bigint", null, "19", "0", "NO", "auto_increment", "", "主键", "NULL"}
        });
        when(columns.executeQuery()).thenReturn(columnRows);
        ResultSet indexRows = rows(new String[][]{
                {"PRIMARY", "0", "1", "id", null}
        });
        when(indexes.executeQuery()).thenReturn(indexRows);
        ResultSet commentRows = rows(new String[][]{{"订单主表"}});
        when(comment.executeQuery()).thenReturn(commentRows);
        String ddl = "CREATE TABLE `orders_00` (\n  `id` bigint NOT NULL AUTO_INCREMENT,"
                + "\n  PRIMARY KEY (`id`)\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='订单主表'";
        Statement ddlStatement = mock(Statement.class);
        when(connection.createStatement()).thenReturn(ddlStatement);
        ResultSet ddlRows = rows(new String[][]{{"orders_00", ddl}});
        when(ddlStatement.executeQuery("SHOW CREATE TABLE `app`.`orders_00`"))
                .thenReturn(ddlRows);
        resolver.resolved = resolved(
                mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);

        InfrastructureTableMetadataVO metadata = scanner.tableMetadata(
                mysqlSource(), tableTarget(InfrastructureProductType.MYSQL));

        assertEquals(ddl, metadata.getDdl());
        org.junit.jupiter.api.Assertions.assertFalse(metadata.isDdlTruncated());
        assertEquals("id", metadata.getColumns().get(0).getName());
    }

    @Test
    void postgresViewTableMetadataUsesViewColumnsWithoutIndexes() throws Exception {
        // Day 4:PG 视图列结构快照——视图列走 POSTGRES_VIEW_COLUMNS_SQL,索引恒空
        Connection connection = mock(Connection.class);
        PreparedStatement viewColumns = mock(PreparedStatement.class);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.POSTGRES_VIEW_COLUMNS_SQL)).thenReturn(viewColumns);
        ResultSet viewRows = rows(new String[][]{
                {"1", "order_id", "uuid", "f", null, "订单 ID"},
                {"2", "amount", "numeric(18,2)", "t", "0", null}
        });
        when(viewColumns.executeQuery()).thenReturn(viewRows);
        PreparedStatement tableComment = mock(PreparedStatement.class);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.POSTGRES_TABLE_COMMENT_SQL)).thenReturn(tableComment);
        ResultSet commentRows = rows(new String[][]{{null}});
        when(tableComment.executeQuery()).thenReturn(commentRows);
        RecordingResolver resolver = new RecordingResolver();
        resolver.resolved = resolved(
                postgresSource(), "jdbc:postgresql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);

        InfrastructureTableMetadataVO metadata = scanner.tableMetadata(
                postgresSource(), tableTarget(InfrastructureProductType.POSTGRESQL));

        assertEquals(2, metadata.getColumns().size());
        assertEquals("order_id", metadata.getColumns().get(0).getName());
        assertEquals("订单 ID", metadata.getColumns().get(0).getComment());
        assertTrue(metadata.getIndexes().isEmpty());
        assertFalse(metadata.getColumns().get(1).isNullable());
    }

    @Test
    void mysqlDdlFailureLeavesColumnsAndIndexesIntact() throws Exception {
        // DDL 拉取失败仅留白（ddl=null），字段/索引/注释照常返回——降级不断链
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        PreparedStatement columns = mock(PreparedStatement.class);
        PreparedStatement viewColumns = mock(PreparedStatement.class);
        PreparedStatement indexes = mock(PreparedStatement.class);
        PreparedStatement comment = mock(PreparedStatement.class);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_COLUMNS_SQL))
                .thenReturn(columns);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_INDEXES_SQL))
                .thenReturn(indexes);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_COMMENT_SQL))
                .thenReturn(comment);
        ResultSet columnRows = rows(new String[][]{
                {"1", "id", "bigint", null, "19", "0", "NO", "", "", null, "NULL"}
        });
        when(columns.executeQuery()).thenReturn(columnRows);
        ResultSet indexRows = rows(new String[][]{
                {"PRIMARY", "0", "1", "id", null}
        });
        when(indexes.executeQuery()).thenReturn(indexRows);
        ResultSet commentRows = rows(new String[][]{{null}});
        when(comment.executeQuery()).thenReturn(commentRows);
        when(connection.createStatement()).thenThrow(new SQLException("SHOW command denied"));
        resolver.resolved = resolved(
                mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);

        InfrastructureTableMetadataVO metadata = scanner.tableMetadata(
                mysqlSource(), tableTarget(InfrastructureProductType.MYSQL));

        assertNull(metadata.getDdl());
        assertEquals(1, metadata.getColumns().size());
        assertEquals(1, metadata.getIndexes().size());
    }

    @Test
    void mysqlDdlOverLimitIsTruncatedWithHonestFlag() throws Exception {
        // 512KB 上限防御：超长 DDL 截断 + ddlTruncated=true（前端标注）
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        PreparedStatement columns = mock(PreparedStatement.class);
        PreparedStatement viewColumns = mock(PreparedStatement.class);
        PreparedStatement indexes = mock(PreparedStatement.class);
        PreparedStatement comment = mock(PreparedStatement.class);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_COLUMNS_SQL))
                .thenReturn(columns);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_INDEXES_SQL))
                .thenReturn(indexes);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_COMMENT_SQL))
                .thenReturn(comment);
        ResultSet columnRows = rows(new String[][]{
                {"1", "id", "bigint", null, "19", "0", "NO", "", "", null, "NULL"}
        });
        when(columns.executeQuery()).thenReturn(columnRows);
        ResultSet indexRows = rows(new String[][]{
                {"PRIMARY", "0", "1", "id", null}
        });
        when(indexes.executeQuery()).thenReturn(indexRows);
        ResultSet commentRows = rows(new String[][]{{null}});
        when(comment.executeQuery()).thenReturn(commentRows);
        String oversized = "CREATE TABLE `orders_00` ("
                + String.join("", Collections.nCopies(600 * 1024, "x")) + ")";
        Statement ddlStatement = mock(Statement.class);
        when(connection.createStatement()).thenReturn(ddlStatement);
        ResultSet ddlRows = rows(new String[][]{{"orders_00", oversized}});
        when(ddlStatement.executeQuery("SHOW CREATE TABLE `app`.`orders_00`"))
                .thenReturn(ddlRows);
        resolver.resolved = resolved(
                mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);

        InfrastructureTableMetadataVO metadata = scanner.tableMetadata(
                mysqlSource(), tableTarget(InfrastructureProductType.MYSQL));

        assertEquals(512 * 1024, metadata.getDdl().length());
        org.junit.jupiter.api.Assertions.assertTrue(metadata.isDdlTruncated());
    }

    @Test
    void postgresTableMetadataAssemblesDdlFromCatalogSections() throws Exception {
        // 1.0.5 DDL 波次 PG 拼装链：六段 catalog 查询全桩 → DDL 含列/约束/分区/索引/注释
        Connection connection = mock(Connection.class);
        PreparedStatement columns = mock(PreparedStatement.class);
        PreparedStatement viewColumns = mock(PreparedStatement.class);
        PreparedStatement indexes = mock(PreparedStatement.class);
        PreparedStatement comment = mock(PreparedStatement.class);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.POSTGRES_VIEW_COLUMNS_SQL)).thenReturn(viewColumns);
        ResultSet viewRows = rows(new String[][]{});
        when(viewColumns.executeQuery()).thenReturn(viewRows);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.POSTGRES_TABLE_COLUMNS_SQL)).thenReturn(columns);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.POSTGRES_TABLE_INDEXES_SQL)).thenReturn(indexes);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.POSTGRES_TABLE_COMMENT_SQL)).thenReturn(comment);
        ResultSet columnRows = rows(new String[][]{
                {"1", "id", "int8", null, "19", "0", "NO", "NEVER", "BY DEFAULT", null, "NULL"}
        });
        when(columns.executeQuery()).thenReturn(columnRows);
        ResultSet indexRows = rows(new String[][]{
                {"events_pkey", "true", "true", "1", "id"}
        });
        when(indexes.executeQuery()).thenReturn(indexRows);
        ResultSet commentRows = rows(new String[][]{{"事件表"}});
        when(comment.executeQuery()).thenReturn(commentRows);
        // DDL 六段桩：列段（format_type 完整形态）/约束/索引/表属性（分区）/触发器/规则
        PreparedStatement ddlColumns = mock(PreparedStatement.class);
        PreparedStatement ddlConstraints = mock(PreparedStatement.class);
        PreparedStatement ddlIndexes = mock(PreparedStatement.class);
        PreparedStatement ddlTableInfo = mock(PreparedStatement.class);
        PreparedStatement ddlTriggers = mock(PreparedStatement.class);
        PreparedStatement ddlRules = mock(PreparedStatement.class);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_COLUMNS_SQL))
                .thenReturn(ddlColumns);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_CONSTRAINTS_SQL))
                .thenReturn(ddlConstraints);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_INDEXES_SQL))
                .thenReturn(ddlIndexes);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_TABLEINFO_SQL))
                .thenReturn(ddlTableInfo);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_TRIGGERS_SQL))
                .thenReturn(ddlTriggers);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_RULES_SQL))
                .thenReturn(ddlRules);
        ResultSet ddlColumnRows = rows(new String[][]{
                {"id", "bigint", "t", "nextval('events_id_seq'::regclass)", "d", "f", null}
        });
        when(ddlColumns.executeQuery()).thenReturn(ddlColumnRows);
        ResultSet ddlConstraintRows = rows(new String[][]{
                {"events_pkey", "p", "PRIMARY KEY (id)"}
        });
        when(ddlConstraints.executeQuery()).thenReturn(ddlConstraintRows);
        ResultSet ddlIndexRows = rows(new String[][]{
                {"CREATE INDEX idx_events_ts ON app.events USING btree (created_at)"}
        });
        when(ddlIndexes.executeQuery()).thenReturn(ddlIndexRows);
        ResultSet ddlTableInfoRows = rows(new String[][]{
                {"RANGE (created_at)", null, null, "pg_default", "f", "事件表", "12"}
        });
        when(ddlTableInfo.executeQuery()).thenReturn(ddlTableInfoRows);
        ResultSet ddlTriggerRows = rows(new String[][]{
                {"trg_audit", "CREATE TRIGGER trg_audit AFTER INSERT ON app.events EXECUTE FUNCTION f()"}
        });
        when(ddlTriggers.executeQuery()).thenReturn(ddlTriggerRows);
        ResultSet ddlRuleRows = rows(new String[][]{});
        when(ddlRules.executeQuery()).thenReturn(ddlRuleRows);
        RecordingResolver resolver = new RecordingResolver();
        resolver.resolved = resolved(
                postgresSource(), "jdbc:postgresql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);

        InfrastructureTableMetadataVO metadata = scanner.tableMetadata(
                postgresSource(), tableTarget(InfrastructureProductType.POSTGRESQL));

        String ddl = metadata.getDdl();
        org.junit.jupiter.api.Assertions.assertNotNull(ddl, "pg ddl must be assembled");
        org.junit.jupiter.api.Assertions.assertTrue(
                ddl.contains("CREATE TABLE \"app\".\"orders_00\""), ddl);
        org.junit.jupiter.api.Assertions.assertTrue(
                ddl.contains("GENERATED BY DEFAULT AS IDENTITY"), ddl);
        org.junit.jupiter.api.Assertions.assertTrue(
                ddl.contains("CONSTRAINT \"events_pkey\" PRIMARY KEY (id)"), ddl);
        org.junit.jupiter.api.Assertions.assertTrue(
                ddl.contains("PARTITION BY RANGE (created_at)"), ddl);
        org.junit.jupiter.api.Assertions.assertTrue(
                ddl.contains("CREATE INDEX idx_events_ts"), ddl);
        org.junit.jupiter.api.Assertions.assertTrue(
                ddl.contains("COMMENT ON TABLE \"app\".\"orders_00\" IS '事件表';"), ddl);
        // 触发器走附加段不进主体；分区子表计数也入附加段（child_count=12）
        org.junit.jupiter.api.Assertions.assertFalse(ddl.contains("CREATE TRIGGER"), ddl);
        assertEquals(2, metadata.getDdlSections().size());
        assertEquals("trg_audit", metadata.getDdlSections().get(0).getName());
        assertEquals("分区子表", metadata.getDdlSections().get(1).getName());
    }

    @Test
    void postgresDdlSectionFailureDegradesToColumnsOnly() throws Exception {
        // 段级降级：约束段抛错（42883 形态兼容性失败）→ DDL 仅剩列段，不断链
        Connection connection = mock(Connection.class);
        PreparedStatement columns = mock(PreparedStatement.class);
        PreparedStatement viewColumns = mock(PreparedStatement.class);
        PreparedStatement indexes = mock(PreparedStatement.class);
        PreparedStatement comment = mock(PreparedStatement.class);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.POSTGRES_VIEW_COLUMNS_SQL)).thenReturn(viewColumns);
        ResultSet viewRows = rows(new String[][]{});
        when(viewColumns.executeQuery()).thenReturn(viewRows);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.POSTGRES_TABLE_COLUMNS_SQL)).thenReturn(columns);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.POSTGRES_TABLE_INDEXES_SQL)).thenReturn(indexes);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.POSTGRES_TABLE_COMMENT_SQL)).thenReturn(comment);
        ResultSet columnRows = rows(new String[][]{
                {"1", "id", "int8", null, "19", "0", "NO", "NEVER", "", null, "NULL"}
        });
        when(columns.executeQuery()).thenReturn(columnRows);
        ResultSet indexRows = rows(new String[][]{
                {"orders_pkey", "true", "true", "1", "id"}
        });
        when(indexes.executeQuery()).thenReturn(indexRows);
        ResultSet commentRows = rows(new String[][]{{null}});
        when(comment.executeQuery()).thenReturn(commentRows);
        PreparedStatement ddlColumns = mock(PreparedStatement.class);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_COLUMNS_SQL))
                .thenReturn(ddlColumns);
        ResultSet ddlColumnRows = rows(new String[][]{
                {"id", "bigint", "t", null, "", "f", null}
        });
        when(ddlColumns.executeQuery()).thenReturn(ddlColumnRows);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_CONSTRAINTS_SQL))
                .thenThrow(new SQLException("function pg_get_constraintdef(oid) does not exist"));
        PreparedStatement ddlIndexes = mock(PreparedStatement.class);
        PreparedStatement ddlTableInfo = mock(PreparedStatement.class);
        PreparedStatement ddlTriggers = mock(PreparedStatement.class);
        PreparedStatement ddlRules = mock(PreparedStatement.class);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_INDEXES_SQL))
                .thenReturn(ddlIndexes);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_TABLEINFO_SQL))
                .thenReturn(ddlTableInfo);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_TRIGGERS_SQL))
                .thenReturn(ddlTriggers);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_RULES_SQL))
                .thenReturn(ddlRules);
        ResultSet ddlIndexRows = rows(new String[][]{});
        when(ddlIndexes.executeQuery()).thenReturn(ddlIndexRows);
        ResultSet ddlTableInfoRows = rows(new String[][]{
                {null, null, null, "pg_default", "f", null, null}
        });
        when(ddlTableInfo.executeQuery()).thenReturn(ddlTableInfoRows);
        ResultSet ddlTriggerRows = rows(new String[][]{});
        when(ddlTriggers.executeQuery()).thenReturn(ddlTriggerRows);
        ResultSet ddlRuleRows = rows(new String[][]{});
        when(ddlRules.executeQuery()).thenReturn(ddlRuleRows);
        RecordingResolver resolver = new RecordingResolver();
        resolver.resolved = resolved(
                postgresSource(), "jdbc:postgresql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);

        InfrastructureTableMetadataVO metadata = scanner.tableMetadata(
                postgresSource(), tableTarget(InfrastructureProductType.POSTGRESQL));

        String ddl = metadata.getDdl();
        org.junit.jupiter.api.Assertions.assertNotNull(ddl);
        org.junit.jupiter.api.Assertions.assertTrue(
                ddl.contains("\"id\" bigint NOT NULL"), ddl);
        org.junit.jupiter.api.Assertions.assertFalse(ddl.contains("CONSTRAINT"), ddl);
        // 字段/索引视图照常
        assertEquals(1, metadata.getColumns().size());
    }

    @Test
    void postgresDdlColumnsFallBackToLegacySqlOnOlderEngines() throws Exception {
        // 老 PG/PolarDB 无 attidentity 列（PG<10）——列段报 42704 时退到无 identity 的
        // 兼容版 SQL 重试，DDL 仍产出（identity 语义在老库本就不存在）
        Connection connection = mock(Connection.class);
        PreparedStatement columns = mock(PreparedStatement.class);
        PreparedStatement viewColumns = mock(PreparedStatement.class);
        PreparedStatement indexes = mock(PreparedStatement.class);
        PreparedStatement comment = mock(PreparedStatement.class);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.POSTGRES_VIEW_COLUMNS_SQL)).thenReturn(viewColumns);
        ResultSet viewRows = rows(new String[][]{});
        when(viewColumns.executeQuery()).thenReturn(viewRows);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.POSTGRES_TABLE_COLUMNS_SQL)).thenReturn(columns);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.POSTGRES_TABLE_INDEXES_SQL)).thenReturn(indexes);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.POSTGRES_TABLE_COMMENT_SQL)).thenReturn(comment);
        ResultSet columnRows = rows(new String[][]{
                {"1", "id", "int8", null, "19", "0", "NO", "NEVER", "", null, "NULL"}
        });
        when(columns.executeQuery()).thenReturn(columnRows);
        ResultSet indexRows = rows(new String[][]{
                {"orders_pkey", "true", "true", "1", "id"}
        });
        when(indexes.executeQuery()).thenReturn(indexRows);
        ResultSet commentRows = rows(new String[][]{{null}});
        when(comment.executeQuery()).thenReturn(commentRows);
        PreparedStatement ddlColumns = mock(PreparedStatement.class);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_COLUMNS_SQL))
                .thenThrow(new SQLException("ERROR: column a.attidentity does not exist"));
        PreparedStatement ddlColumnsLegacy = mock(PreparedStatement.class);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_COLUMNS_LEGACY_SQL))
                .thenReturn(ddlColumnsLegacy);
        ResultSet legacyRows = rows(new String[][]{
                {"id", "bigint", "t", "nextval('orders_id_seq'::regclass)", "t", null}
        });
        when(ddlColumnsLegacy.executeQuery()).thenReturn(legacyRows);
        PreparedStatement ddlConstraints = mock(PreparedStatement.class);
        PreparedStatement ddlIndexes = mock(PreparedStatement.class);
        PreparedStatement ddlTableInfo = mock(PreparedStatement.class);
        PreparedStatement ddlTriggers = mock(PreparedStatement.class);
        PreparedStatement ddlRules = mock(PreparedStatement.class);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_CONSTRAINTS_SQL))
                .thenReturn(ddlConstraints);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_INDEXES_SQL))
                .thenReturn(ddlIndexes);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_TABLEINFO_SQL))
                .thenReturn(ddlTableInfo);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_TRIGGERS_SQL))
                .thenReturn(ddlTriggers);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.PG_DDL_RULES_SQL))
                .thenReturn(ddlRules);
        ResultSet ddlConstraintRows = rows(new String[][]{
                {"orders_pkey", "p", "PRIMARY KEY (id)"}
        });
        when(ddlConstraints.executeQuery()).thenReturn(ddlConstraintRows);
        ResultSet ddlIndexRows = rows(new String[][]{});
        when(ddlIndexes.executeQuery()).thenReturn(ddlIndexRows);
        ResultSet ddlTableInfoRows = rows(new String[][]{
                {null, null, null, "pg_default", "f", null, null}
        });
        when(ddlTableInfo.executeQuery()).thenReturn(ddlTableInfoRows);
        ResultSet ddlTriggerRows = rows(new String[][]{});
        when(ddlTriggers.executeQuery()).thenReturn(ddlTriggerRows);
        ResultSet ddlRuleRows = rows(new String[][]{});
        when(ddlRules.executeQuery()).thenReturn(ddlRuleRows);
        RecordingResolver resolver = new RecordingResolver();
        resolver.resolved = resolved(
                postgresSource(), "jdbc:postgresql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);

        InfrastructureTableMetadataVO metadata = scanner.tableMetadata(
                postgresSource(), tableTarget(InfrastructureProductType.POSTGRESQL));

        String ddl = metadata.getDdl();
        org.junit.jupiter.api.Assertions.assertNotNull(ddl,
                "legacy fallback must still produce ddl");
        // legacy 版无 identity 列：serial 折叠生效（owned+nextval → bigserial）
        org.junit.jupiter.api.Assertions.assertTrue(
                ddl.contains("\"id\" bigserial NOT NULL"), ddl);
        org.junit.jupiter.api.Assertions.assertFalse(
                ddl.contains("GENERATED"), "legacy engine has no identity clause: " + ddl);
    }

    @Test
    void postgresTableMetadataReadsCommentsWithBoundParameters()
            throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement viewColumns = mock(PreparedStatement.class);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.POSTGRES_VIEW_COLUMNS_SQL)).thenReturn(viewColumns);
        ResultSet viewRows = rows(new String[][]{});
        when(viewColumns.executeQuery()).thenReturn(viewRows);
        PreparedStatement columns = mock(PreparedStatement.class);
        PreparedStatement indexes = mock(PreparedStatement.class);
        PreparedStatement comment = mock(PreparedStatement.class);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.POSTGRES_TABLE_COLUMNS_SQL))
                .thenReturn(columns);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.POSTGRES_TABLE_INDEXES_SQL))
                .thenReturn(indexes);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.POSTGRES_TABLE_COMMENT_SQL))
                .thenReturn(comment);
        ResultSet columnRows = rows(new String[][]{
                {"1", "id", "int8", null, "19", "0", "NO", "NEVER", "BY DEFAULT", "\u4e3b\u952e", "NULL"},
                {"2", "name", "varchar", "64", null, null, "YES", "NEVER", null, null, "NULL"}
        });
        ResultSet indexRows = rows(new String[][]{
                {"orders_pkey", "true", "true", "1", "id"}
        });
        ResultSet commentRows = rows(new String[][]{
                {"\u8ba2\u5355\u4e3b\u8868"}
        });
        when(columns.executeQuery()).thenReturn(columnRows);
        when(indexes.executeQuery()).thenReturn(indexRows);
        when(comment.executeQuery()).thenReturn(commentRows);
        RecordingResolver resolver = new RecordingResolver();
        resolver.resolved = resolved(
                postgresSource(), "jdbc:postgresql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);

        InfrastructureTableMetadataVO metadata = scanner.tableMetadata(
                postgresSource(), tableTarget(InfrastructureProductType.POSTGRESQL));

        assertEquals("\u8ba2\u5355\u4e3b\u8868", metadata.getTableComment());
        assertEquals("\u4e3b\u952e", metadata.getColumns().get(0).getComment());
        assertNull(metadata.getColumns().get(1).getComment());
        verify(comment).setString(1, "app");
        verify(comment).setString(2, "orders_00");
    }

    @Test
    void tableMetadataToleratesMissingTableComment() throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement comment = mock(PreparedStatement.class);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.MYSQL_TABLE_COMMENT_SQL))
                .thenReturn(comment);
        ResultSet commentRows = rows(new String[][]{});
        when(comment.executeQuery()).thenReturn(commentRows);

        InfrastructureTableMetadataVO metadata = mysqlTableMetadata(connection);

        assertNull(metadata.getTableComment());
        assertEquals("id", metadata.getColumns().get(0).getName());
    }

    @Test
    void tableMetadataToleratesTableCommentQueryFailure() throws Exception {
        Connection connection = mock(Connection.class);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.MYSQL_TABLE_COMMENT_SQL))
                .thenThrow(new SQLException("permission denied"));

        InfrastructureTableMetadataVO metadata = mysqlTableMetadata(connection);

        assertNull(metadata.getTableComment());
        assertEquals(3, metadata.getColumns().size());
    }

    @Test
    void productionTableMetadataAllowsReadWriteCredential() throws Exception {
        // 政策修订（2026-08-21）：生产带写权限的连接允许元数据访问——凭据模式
        // （READ_ONLY_PREFIX）不再是门控；无写保证由「仅元数据 SELECT」结构性承担。
        InfrastructureSource source = productionSource();
        RecordingResolver resolver = new RecordingResolver();
        resolver.resolved = resolved(source, "jdbc:mysql://db.test/app", "reader", "secret");
        Connection connection = mock(Connection.class);
        stubMysqlTableMetadata(connection);
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver,
                mock(AliyunCloudInventoryGateway.class), new NoopVerifier(),
                connection, mock(InfrastructurePermissionProofService.class));

        InfrastructureTableMetadataVO metadata = scanner.tableMetadata(
                source, tableTarget(InfrastructureProductType.MYSQL));

        assertEquals("orders_00", metadata.getPhysicalResourceName());
    }

    @Test
    void productionTableMetadataProceedsWithoutObserveOnlyProof() throws Exception {
        // 政策修订（2026-08-21）：observe-only 证明是展示语义非门控——未证明/过期
        // 均继续（证据照采，凭据状态如实展示 read-write）。
        Connection connection = mock(Connection.class);
        stubMysqlTableMetadata(connection);
        InfrastructurePermissionProofService proofService = mock(InfrastructurePermissionProofService.class);
        when(proofService.currentProof("connection", "PROD", NOW))
                .thenReturn(PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"));

        InfrastructureTableMetadataVO metadata = productionTableMetadata(
                connection, proofService);

        assertEquals("orders_00", metadata.getPhysicalResourceName());
    }

    @Test
    void productionTableMetadataProceedsWithExpiredObserveOnlyProof() throws Exception {
        Connection connection = mock(Connection.class);
        stubMysqlTableMetadata(connection);
        InfrastructurePermissionProofService proofService = mock(InfrastructurePermissionProofService.class);
        when(proofService.currentProof("connection", "PROD", NOW))
                .thenReturn(PermissionProofFact.provenObserveOnly(
                        Collections.singletonList("SELECT_ONLY"),
                        NOW.minusSeconds(7200), NOW.minusSeconds(60)));

        InfrastructureTableMetadataVO metadata = productionTableMetadata(
                connection, proofService);

        assertEquals("orders_00", metadata.getPhysicalResourceName());
    }

    @Test
    void productionTableMetadataProceedsWithoutProofService() throws Exception {
        // 政策修订（2026-08-21）：证据服务缺失不再中断——展示性依赖非门控。
        Connection connection = mock(Connection.class);
        stubMysqlTableMetadata(connection);

        InfrastructureTableMetadataVO metadata = productionTableMetadata(
                connection, null);

        assertEquals("orders_00", metadata.getPhysicalResourceName());
    }

    @Test
    void productionTableMetadataAllowsProvenObserveOnly() throws Exception {
        Connection connection = mock(Connection.class);
        stubMysqlTableMetadata(connection);
        InfrastructurePermissionProofService proofService = mock(InfrastructurePermissionProofService.class);
        when(proofService.currentProof("connection", "PROD", NOW))
                .thenReturn(PermissionProofFact.provenObserveOnly(
                        Collections.singletonList("SELECT_ONLY"),
                        NOW.minusSeconds(60), NOW.plusSeconds(3600)));

        InfrastructureTableMetadataVO metadata = productionTableMetadata(
                connection, proofService);

        assertEquals("orders_00", metadata.getPhysicalResourceName());
        assertEquals("id", metadata.getColumns().get(0).getName());
        verify(proofService).proveAndStore(
                org.mockito.ArgumentMatchers.any(ResolvedInfrastructureConnection.class),
                eq("PROD"), same(connection), isNull(), eq("reader"));
    }

    @Test
    void nonProductionTableMetadataSkipsObservationGuard() throws Exception {
        Connection connection = mock(Connection.class);
        stubMysqlTableMetadata(connection);
        InfrastructurePermissionProofService proofService = mock(InfrastructurePermissionProofService.class);
        RecordingResolver resolver = new RecordingResolver();
        resolver.resolved = resolved(
                mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver,
                mock(AliyunCloudInventoryGateway.class), new NoopVerifier(),
                connection, proofService);

        InfrastructureTableMetadataVO metadata = scanner.tableMetadata(
                mysqlSource(), tableTarget(InfrastructureProductType.MYSQL));

        assertEquals("orders_00", metadata.getPhysicalResourceName());
        verify(proofService, never()).currentProof(anyString(), anyString(),
                org.mockito.ArgumentMatchers.any(Instant.class));
    }

    @Test
    void productionScanProceedsWithoutObserveOnlyProofForDeeperTypes() throws Exception {
        // 政策修订（2026-08-21）：生产元数据扫描不再要求 observe-only 证明——
        // 元数据列举照常执行（无写保证=仅元数据 SELECT 的结构性约束）。
        Connection connection = mock(Connection.class);
        Statement tables = mock(Statement.class);
        when(connection.createStatement()).thenReturn(tables);
        ResultSet schemataRows = rows(new String[][]{{"app"}});
        ResultSet tableRows = rows(new String[][]{{"app", "orders_00"}});
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_SCHEMATA_SQL))
                .thenReturn(schemataRows);
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL))
                .thenReturn(tableRows);
        InfrastructurePermissionProofService proofService = mock(InfrastructurePermissionProofService.class);
        when(proofService.currentProof("connection", "PROD", NOW))
                .thenReturn(PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"));
        InfrastructureSource source = productionSource();
        RecordingResolver resolver = new RecordingResolver();
        resolver.resolved = readOnlyResolved(source);
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver,
                mock(AliyunCloudInventoryGateway.class), new NoopVerifier(),
                connection, proofService);

        InfrastructureScanBatch batch = scanner.scan(source,
                EnumSet.of(InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.DATABASE));

        // 门控语义已移除：批次不得再以凭据/证明失败收场（本用例干净通过，无错误码）
        org.junit.jupiter.api.Assertions.assertNull(batch.getErrorCode());
    }

    @Test
    void postgresScanBuildsFingerprintsWithoutDependingOnIndexNames()
            throws Exception {
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement tables = mock(Statement.class);
        Statement meta = mock(Statement.class);
        Statement columns = mock(Statement.class);
        Statement indexes = mock(Statement.class);
        when(connection.createStatement()).thenReturn(tables, meta, columns, indexes);
        ResultSet tableRows = rows(new String[][]{
                {"public", "ledger_2026_01"},
                {"public", "ledger_2026_02"}
        });
        ResultSet columnRows = rows(new String[][]{
                {"public", "ledger_2026_01", "1", "id", "int8", null, "64", "0", "NO", "NEVER", null},
                {"public", "ledger_2026_02", "1", "id", "int8", null, "64", "0", "NO", "NEVER", null}
        });
        ResultSet indexRows = rows(new String[][]{
                {"public", "ledger_2026_01", "ledger_jan_pk", "true", "true", "1", "id"},
                {"public", "ledger_2026_02", "ledger_feb_pk", "true", "true", "1", "id"}
        });
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_TABLES_SQL))
                .thenReturn(tableRows);
        when(columns.executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_COLUMNS_SQL))
                .thenReturn(columnRows);
        when(indexes.executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_INDEXES_SQL))
                .thenReturn(indexRows);
        resolver.resolved = resolved(
                postgresSource(), "jdbc:postgresql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);

        InfrastructureScanBatch batch = scanner.scan(
                postgresSource(), Collections.singleton(InfrastructureResourceType.TABLE));

        ScannedInfrastructureResource january = resource(batch, "ledger_2026_01");
        ScannedInfrastructureResource february = resource(batch, "ledger_2026_02");
        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals("ledger", january.getLogicalResourceName());
        assertEquals("ledger", february.getLogicalResourceName());
        assertEquals(InfrastructureShardPattern.MONTH, january.getShardPattern());
        assertEquals(january.getStructureFingerprint(), february.getStructureFingerprint());
        verify(tables).executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_TABLES_SQL);
        verify(columns).executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_COLUMNS_SQL);
        verify(indexes).executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_INDEXES_SQL);
    }

    @Test
    void mysqlScanEnrichesTableAttributesAndCollectsViews() throws Exception {
        // 元信息增强（用户拍板）：meta 查询在 GC 治理重构后提前到 tables 之后、columns/indexes
        // 之前（兼作结构签名探针），创建时间/更新时间/预估行数/引擎/表注释进目录属性，视图补收录。
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement tables = mock(Statement.class);
        Statement columns = mock(Statement.class);
        Statement indexes = mock(Statement.class);
        Statement meta = mock(Statement.class);
        when(connection.createStatement()).thenReturn(tables, meta, columns, indexes);
        ResultSet tableRows = rows(new String[][]{{"app", "orders"}});
        ResultSet columnRows = rows(new String[][]{});
        ResultSet indexRows = rows(new String[][]{});
        // 2026-09-01 元信息补采：meta 查询尾部新增 auto_increment/collation/size_bytes 三列
        // 2026-09-14 GC 治理：meta 尾部再补 update_time（第 11 列，结构签名 DDL 信号）
        ResultSet metaRows = rows(new String[][]{
                {"app", "orders", "BASE TABLE", "InnoDB", "128000",
                        "2026-08-01 10:00:00.0", "订单主表", "3000001", "utf8mb4_0900_ai_ci", "128000",
                        "2026-08-05 12:00:00"},
                {"app", "v_orders", "VIEW", null, null, "2026-08-02 00:00:00", null, null, null, null,
                        null}
        });
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL)).thenReturn(tableRows);
        when(columns.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL)).thenReturn(columnRows);
        when(indexes.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_INDEXES_SQL)).thenReturn(indexRows);
        when(meta.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_META_SQL)).thenReturn(metaRows);
        resolver.resolved = resolved(
                mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);

        InfrastructureScanBatch batch = scanner.scan(
                mysqlSource(), Collections.singleton(InfrastructureResourceType.TABLE));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        ScannedInfrastructureResource orders = resource(batch, "orders");
        assertEquals("TABLE", orders.getSafeAttributes().get("relationKind"));
        assertEquals("128000", orders.getSafeAttributes().get("estimatedRows"));
        // 2026-09-01 元信息补采：自增/排序规则/数据大小
        assertEquals("3000001", orders.getSafeAttributes().get("autoIncrement"));
        assertEquals("utf8mb4_0900_ai_ci", orders.getSafeAttributes().get("collation"));
        assertEquals("128000", orders.getSafeAttributes().get("sizeBytes"));
        assertEquals("InnoDB", orders.getSafeAttributes().get("engine"));
        assertEquals("订单主表", orders.getSafeAttributes().get("tableComment"));
        // JDBC getString 对 DATETIME 可能带小数秒尾巴，落库前清洗掉
        assertEquals("2026-08-01 10:00:00", orders.getSafeAttributes().get("createdAt"));
        ScannedInfrastructureResource view = resource(batch, "v_orders");
        assertEquals("VIEW", view.getSafeAttributes().get("relationKind"));
        assertFalse(view.getSafeAttributes().containsKey("engine"));
        assertFalse(view.getSafeAttributes().containsKey("estimatedRows"));
    }

    @Test
    void postgresScanEnrichesTableAttributesAndCollectsMaterializedViews() throws Exception {
        // PG 元信息来自 pg_catalog：relkind 区分表/分区表/视图/物化视图，reltuples 是优化器
        // 预估行数（-1 表示从未 ANALYZE——不谎报为 0）。PG 系统目录不记录对象创建时间，
        // createdAt 不出现是诚实留白。物化视图不在 information_schema.tables 里，靠 pg_class 补收录。
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement tables = mock(Statement.class);
        Statement columns = mock(Statement.class);
        Statement indexes = mock(Statement.class);
        Statement meta = mock(Statement.class);
        when(connection.createStatement()).thenReturn(tables, meta, columns, indexes);
        ResultSet tableRows = rows(new String[][]{{"public", "orders"}});
        ResultSet columnRows = rows(new String[][]{});
        ResultSet indexRows = rows(new String[][]{});
        ResultSet metaRows = rows(new String[][]{
                {"public", "orders", "r", "120000"},
                {"public", "sales_mv", "m", "5000"},
                {"public", "v_orders", "v", "-1"}
        });
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_TABLES_SQL)).thenReturn(tableRows);
        when(columns.executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_COLUMNS_SQL)).thenReturn(columnRows);
        when(indexes.executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_INDEXES_SQL)).thenReturn(indexRows);
        when(meta.executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_TABLES_META_SQL)).thenReturn(metaRows);
        resolver.resolved = resolved(
                postgresSource(), "jdbc:postgresql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);

        InfrastructureScanBatch batch = scanner.scan(
                postgresSource(), Collections.singleton(InfrastructureResourceType.TABLE));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        ScannedInfrastructureResource orders = resource(batch, "orders");
        assertEquals("TABLE", orders.getSafeAttributes().get("relationKind"));
        assertEquals("120000", orders.getSafeAttributes().get("estimatedRows"));
        assertFalse(orders.getSafeAttributes().containsKey("createdAt"));
        ScannedInfrastructureResource materialized = resource(batch, "sales_mv");
        assertEquals("MATERIALIZED_VIEW", materialized.getSafeAttributes().get("relationKind"));
        assertEquals("5000", materialized.getSafeAttributes().get("estimatedRows"));
        ScannedInfrastructureResource view = resource(batch, "v_orders");
        assertEquals("VIEW", view.getSafeAttributes().get("relationKind"));
        assertFalse(view.getSafeAttributes().containsKey("estimatedRows"));
    }

    @Test
    void tableMetaEnrichmentFailureDegradesToPlainTableRows() throws Exception {
        // meta 增强查询失败（老驱动缺列/只读账号权限收窄/Aurora 系目录差异）必须降级为
        // 基础收录：表仍在、relationKind 兑底 TABLE、无增强属性，绝不得打断整轮扫描。
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement tables = mock(Statement.class);
        Statement columns = mock(Statement.class);
        Statement indexes = mock(Statement.class);
        Statement meta = mock(Statement.class);
        when(connection.createStatement()).thenReturn(tables, meta, columns, indexes);
        ResultSet tableRows = rows(new String[][]{{"app", "orders"}});
        ResultSet columnRows = rows(new String[][]{});
        ResultSet indexRows = rows(new String[][]{});
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL)).thenReturn(tableRows);
        when(columns.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL)).thenReturn(columnRows);
        when(indexes.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_INDEXES_SQL)).thenReturn(indexRows);
        when(meta.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_META_SQL))
                .thenThrow(new SQLException("synthetic meta privilege denied", "42501"));
        resolver.resolved = resolved(
                mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);

        InfrastructureScanBatch batch = scanner.scan(
                mysqlSource(), Collections.singleton(InfrastructureResourceType.TABLE));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        ScannedInfrastructureResource orders = resource(batch, "orders");
        assertEquals("TABLE", orders.getSafeAttributes().get("relationKind"));
        assertFalse(orders.getSafeAttributes().containsKey("estimatedRows"));
        assertFalse(orders.getSafeAttributes().containsKey("engine"));
    }

    @Test
    void jdbcDriverPropertiesUseConfiguredTimeoutUnitsForMysqlAndPostgres() {
        Properties mysql = InfrastructureDatabaseResourceScanner.driverProperties(
                "jdbc:mysql://db.example/test", "readonly", "test-secret", 3, 5);
        Properties postgres = InfrastructureDatabaseResourceScanner.driverProperties(
                "jdbc:postgresql://db.example/test", "readonly", "test-secret", 3, 5);

        assertEquals("readonly", mysql.getProperty("user"));
        assertEquals("test-secret", mysql.getProperty("password"));
        assertEquals("3000", mysql.getProperty("connectTimeout"));
        assertEquals("5000", mysql.getProperty("socketTimeout"));
        assertEquals(null, mysql.getProperty("url"));

        assertEquals("readonly", postgres.getProperty("user"));
        assertEquals("test-secret", postgres.getProperty("password"));
        assertEquals("3", postgres.getProperty("connectTimeout"));
        assertEquals("5", postgres.getProperty("socketTimeout"));
        assertEquals(null, postgres.getProperty("url"));
    }

    @Test
    void mysqlDriverPropertiesEnableCursorFetchForLargeScanResultSets() {
        // T12 实测修正（2026-08-13）：元信息采集本就是实例级批量 SQL（无 N+1），
        // 扫描的堆压力真源是大结果集全量拉取——columns/indexes 单实例可达数万行。
        // useCursorFetch + defaultFetchSize 让 MySQL 驱动按 1000 行分批进堆。
        // PG 侧不动：PG 流式要求非 autocommit，事务语义变化的风险大于收益（PG 目录仅千级行）。
        Properties mysql = InfrastructureDatabaseResourceScanner.driverProperties(
                "jdbc:mysql://db.example/test", "readonly", "test-secret", 3, 5);
        assertEquals("true", mysql.getProperty("useCursorFetch"));
        assertEquals("1000", mysql.getProperty("defaultFetchSize"));

        Properties postgres = InfrastructureDatabaseResourceScanner.driverProperties(
                "jdbc:postgresql://db.example/test", "readonly", "test-secret", 3, 5);
        assertEquals(null, postgres.getProperty("useCursorFetch"));
        assertEquals(null, postgres.getProperty("defaultFetchSize"));
    }

    @Test
    void exposesTheClosedDatabaseProductSet() {
        InfrastructureDatabaseResourceScanner scanner = scanner(new RecordingResolver(), mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), null);
        assertEquals(new LinkedHashSet<>(Arrays.asList(
                InfrastructureProductType.MYSQL, InfrastructureProductType.POLARDB_MYSQL,
                InfrastructureProductType.POSTGRESQL, InfrastructureProductType.POLARDB_POSTGRESQL,
                InfrastructureProductType.RDS, InfrastructureProductType.POLARDB,
                InfrastructureProductType.ORACLE, InfrastructureProductType.SQLSERVER)),
                scanner.productTypes());
    }

    @Test
    void aliyunRdsInstanceIsEmittedBeforeAnyDeepAuthorization() {
        RecordingResolver resolver = new RecordingResolver();
        AliyunCloudInventoryGateway gateway = mock(AliyunCloudInventoryGateway.class);
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, gateway, new NoopVerifier(), null);
        InfrastructureSource source = cloud(InfrastructureProductType.RDS);

        InfrastructureScanBatch batch = scanner.scan(source,
                EnumSet.of(InfrastructureResourceType.INSTANCE, InfrastructureResourceType.DATABASE));

        assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED, batch.getErrorCode());
        assertEquals(1, batch.getResources().size());
        assertEquals("Rds-CaseSensitive", batch.getResources().get(0).getResourceName());
        verifyNoInteractions(gateway);
        assertEquals(0, resolver.resolveCalls);
    }

    @Test
    void unsupportedProviderProductMatrixDoesNotCallResolverOrCloudGateway() {
        for (InfrastructureProviderType provider : InfrastructureProviderType.values()) {
            for (InfrastructureProductType product : Arrays.asList(
                    InfrastructureProductType.MYSQL, InfrastructureProductType.RDS)) {
                RecordingResolver resolver = new RecordingResolver();
                AliyunCloudInventoryGateway gateway = mock(AliyunCloudInventoryGateway.class);
                InfrastructureDatabaseResourceScanner scanner = scanner(resolver, gateway, new NoopVerifier(), null);
                InfrastructureScanBatch batch = scanner.scan(
                        source(provider, product), Collections.singleton(InfrastructureResourceType.INSTANCE));
                boolean supported = provider == InfrastructureProviderType.ALIYUN
                        ? product == InfrastructureProductType.RDS
                        : provider == InfrastructureProviderType.NACOS && product == InfrastructureProductType.MYSQL;
                assertEquals(supported ? InfrastructureScanStatus.SUCCESS : InfrastructureScanStatus.FAILED,
                        batch.getStatus(), provider + "/" + product);
                if (!supported) {
                    assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, batch.getErrorCode());
                    verifyNoInteractions(gateway);
                    assertEquals(0, resolver.resolveCalls);
                }
            }
        }
    }

    @Test
    void mysqlScanUsesOnlyFixedQueriesFiltersSystemSchemasAndClosesConnection() throws Exception {
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement schemata = mock(Statement.class);
        Statement tables = mock(Statement.class);
        Statement columns = mock(Statement.class);
        Statement indexes = mock(Statement.class);
        Statement meta = mock(Statement.class);
        when(connection.createStatement()).thenReturn(schemata, tables, meta, columns, indexes);
        ResultSet mysqlSchemas = rows(new String[][]{{"app"}, {"information_schema"},
                {"mysql"}, {"performance_schema"}, {"sys"}});
        ResultSet mysqlTables = rows(new String[][]{{"app", "orders"},
                {"information_schema", "bad1"}, {"mysql", "bad2"},
                {"performance_schema", "bad3"}, {"sys", "bad4"}});
        ResultSet noColumns = rows(new String[][]{});
        ResultSet noIndexes = rows(new String[][]{});
        when(schemata.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_SCHEMATA_SQL)).thenReturn(mysqlSchemas);
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL)).thenReturn(mysqlTables);
        when(columns.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL))
                .thenReturn(noColumns);
        when(indexes.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_INDEXES_SQL))
                .thenReturn(noIndexes);
        resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);

        InfrastructureScanBatch batch = scanner.scan(mysqlSource(),
                EnumSet.of(InfrastructureResourceType.DATABASE, InfrastructureResourceType.TABLE));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals(3, batch.getResources().size());
        assertEquals(InfrastructureResourceType.INSTANCE, batch.getResources().get(0).getResourceType());
        assertEquals("app", batch.getResources().get(1).getResourceName());
        assertEquals("orders", batch.getResources().get(2).getResourceName());
        verify(schemata).executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_SCHEMATA_SQL);
        verify(tables).executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL);
        verify(connection).close();
    }

    @Test
    void qaScanUsesStandardCredentialOnlyForFixedReadOnlyMetadataQueries() throws Exception {
        InfrastructureSource source = source(
                InfrastructureProviderType.NACOS, InfrastructureProductType.MYSQL, "qa");
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(connection.createStatement()).thenReturn(statement);
        ResultSet schemas = rows(new String[][]{{"app"}});
        when(statement.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_SCHEMATA_SQL))
                .thenReturn(schemas);
        resolver.resolved = resolved(source, "jdbc:mysql://db.test/app", "developer", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new ThrowingVerifier(), connection);

        InfrastructureScanBatch batch = scanner.scan(source,
                Collections.singleton(InfrastructureResourceType.DATABASE));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals(2, batch.getResources().size());
        verify(connection).setReadOnly(true);
        verify(statement).executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_SCHEMATA_SQL);
    }

    @Test
    void metadataListingSqlFailureIsSourcePartialNotReadonlyVerification() throws Exception {
        // 缺陷 C 实锤：listMetadata 阶段的 SQLException（产线实证 PG 42883 函数签名不存在，
        // 1056 次）曾被一律误译 READONLY_VERIFICATION_FAILED，把「元数据读取失败」指成
        // 「只读验证失败」，排查方向整个被带偏。收窄后：元数据阶段译 SOURCE_PARTIAL。
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement schemata = mock(Statement.class);
        when(connection.createStatement()).thenReturn(schemata);
        when(schemata.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_SCHEMATA_SQL))
                .thenThrow(new SQLException("function pg_get_indexdef(oid, bigint, boolean) does not exist",
                        "42883", 0));
        resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);

        InfrastructureScanBatch batch = scanner.scan(mysqlSource(),
                Collections.singleton(InfrastructureResourceType.DATABASE));

        assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, batch.getErrorCode());
    }

    @Test
    void readonlySessionPreparationFailureKeepsReadonlyVerificationCode() throws Exception {
        // 收窄的另一侧必须守住：只读会话建立失败仍属验证域，保留 READONLY_VERIFICATION_FAILED。
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        org.mockito.Mockito.doThrow(new SQLException("cannot set read-only", "25006", 0))
                .when(connection).setReadOnly(true);
        resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);

        InfrastructureScanBatch batch = scanner.scan(mysqlSource(),
                Collections.singleton(InfrastructureResourceType.DATABASE));

        assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED, batch.getErrorCode());
    }

    @Test
    void connectionOpenNetworkFailureScansAsSourceUnreachable() {
        // 缺陷 H 产线实锤（v103-log-recon）：openConnection 阶段的 CommunicationsException
        //（UnknownHostException，sqlState 08S01）曾被一律误译 READONLY_VERIFICATION_FAILED——
        // 把「网络不通/坐标失效」指成「只读凭据失败」，运维会被引导换口令而非查网络。
        // 按 SQL 标准分档：sqlState 08xxx（连接异常类）译 SOURCE_UNREACHABLE。
        RecordingResolver resolver = new RecordingResolver();
        resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = new InfrastructureDatabaseResourceScanner(resolver,
                mock(AliyunCloudInventoryGateway.class), null,
                Collections.singleton(new NoopVerifier()),
                (endpoint, username, password) -> {
                    throw new SQLException("Communications link failure", "08S01", 0);
                },
                Clock.fixed(NOW, ZoneOffset.UTC), null);

        InfrastructureScanBatch batch = scanner.scan(mysqlSource(),
                Collections.singleton(InfrastructureResourceType.DATABASE));

        assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_UNREACHABLE, batch.getErrorCode());
    }

    @Test
    void connectionOpenAuthFailureKeepsReadonlyVerificationCode() {
        // 分档另一侧必须守住：认证拒绝（MySQL 1045，sqlState 28000）仍属凭据验证域。
        RecordingResolver resolver = new RecordingResolver();
        resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = new InfrastructureDatabaseResourceScanner(resolver,
                mock(AliyunCloudInventoryGateway.class), null,
                Collections.singleton(new NoopVerifier()),
                (endpoint, username, password) -> {
                    throw new SQLException("Access denied for user 'reader'@'%'", "28000", 1045);
                },
                Clock.fixed(NOW, ZoneOffset.UTC), null);

        InfrastructureScanBatch batch = scanner.scan(mysqlSource(),
                Collections.singleton(InfrastructureResourceType.DATABASE));

        assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED, batch.getErrorCode());
    }

    @Test
    void connectionOpenWithoutSqlStateKeepsReadonlyVerificationCode() {
        // 无 sqlState 的 SQLException 保守留在凭据域（现状语义不变），不武断标网络。
        RecordingResolver resolver = new RecordingResolver();
        resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = new InfrastructureDatabaseResourceScanner(resolver,
                mock(AliyunCloudInventoryGateway.class), null,
                Collections.singleton(new NoopVerifier()),
                (endpoint, username, password) -> {
                    throw new SQLException("unexpected connection failure", null, 0);
                },
                Clock.fixed(NOW, ZoneOffset.UTC), null);

        InfrastructureScanBatch batch = scanner.scan(mysqlSource(),
                Collections.singleton(InfrastructureResourceType.DATABASE));

        assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED, batch.getErrorCode());
    }

    @Test
    void deepScanConnectionFailureLogsWarnWithoutErrorEvents() {
        // 用户裁决(2026-09-18):「已注册但网络不通」是运行态而非缺陷——降 WARN,
        // 不进「最近 ERROR 日志」告警面板(RecentErrorCollector 只收 ERROR);
        // 反复压制交由 T14 退避。断言整个失败链路零 ERROR 事件、有 [DEEP-SCAN] WARN。
        Logger scannerLogger = (Logger) LoggerFactory.getLogger(InfrastructureDatabaseResourceScanner.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        scannerLogger.addAppender(appender);
        // LEVEL-GUARD：级别过滤发生在源头——root 被别的测试抬到 WARN 时，
        // 只挂 appender 会捕获到空（实测「全量红、单跑绿」）。这里显式设级别并记录原值。
        __prevLevel = scannerLogger.getLevel();
        scannerLogger.setLevel(ch.qos.logback.classic.Level.TRACE);
        // LEVEL-RESTORE 由下方 teardown 负责（若缺失将在守卫中报出）。
        try {
            RecordingResolver resolver = new RecordingResolver();
            resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
            InfrastructureDatabaseResourceScanner scanner = new InfrastructureDatabaseResourceScanner(resolver,
                    mock(AliyunCloudInventoryGateway.class), null,
                    Collections.singleton(new NoopVerifier()),
                    (endpoint, username, password) -> {
                        throw new SQLException("Communications link failure", "08S01", 0);
                    },
                    Clock.fixed(NOW, ZoneOffset.UTC), null);

            InfrastructureScanBatch batch = scanner.scan(mysqlSource(),
                    Collections.singleton(InfrastructureResourceType.DATABASE));

            assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_UNREACHABLE, batch.getErrorCode());
        } finally {
            scannerLogger.detachAppender(appender);
            // LEVEL-RESTORE applied：还原捕获前的级别，避免把 TRACE 留给后面的测试
            scannerLogger.setLevel(__prevLevel);
            appender.stop();
        }
        List<String> errors = errorEvents(appender);
        assertTrue(errors.isEmpty(), "连接不可达失败不得打 ERROR: " + errors);
        assertTrue(appender.list.stream().anyMatch(event -> event.getLevel() == Level.WARN
                        && event.getFormattedMessage().contains("[DEEP-SCAN] SQLException")),
                "连接不可达失败必须落 [DEEP-SCAN] WARN 供追查 sqlState");
    }

    @Test
    void deepScanMetadataListingFailureLogsWarnWithoutErrorEvents() throws Exception {
        // 连接建立后元数据列举失败(如 socketTimeout 5000)同口径:WARN,零 ERROR 事件
        Logger scannerLogger = (Logger) LoggerFactory.getLogger(InfrastructureDatabaseResourceScanner.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        scannerLogger.addAppender(appender);
        // LEVEL-GUARD：级别过滤发生在源头——root 被别的测试抬到 WARN 时，
        // 只挂 appender 会捕获到空（实测「全量红、单跑绿」）。这里显式设级别并记录原值。
        __prevLevel = scannerLogger.getLevel();
        scannerLogger.setLevel(ch.qos.logback.classic.Level.TRACE);
        try {
            RecordingResolver resolver = new RecordingResolver();
            resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
            Connection connection = mock(Connection.class);
            when(connection.createStatement()).thenThrow(
                    new SQLException("Communications link failure", "08S01", 0));
            InfrastructureDatabaseResourceScanner scanner = new InfrastructureDatabaseResourceScanner(resolver,
                    mock(AliyunCloudInventoryGateway.class), null,
                    Collections.singleton(new NoopVerifier()),
                    (endpoint, username, password) -> connection,
                    Clock.fixed(NOW, ZoneOffset.UTC), null);

            InfrastructureScanBatch batch = scanner.scan(mysqlSource(),
                    Collections.singleton(InfrastructureResourceType.TABLE));

            assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        } finally {
            scannerLogger.detachAppender(appender);
            // LEVEL-RESTORE applied：还原捕获前的级别，避免把 TRACE 留给后面的测试
            scannerLogger.setLevel(__prevLevel);
            appender.stop();
        }
        List<String> errors = errorEvents(appender);
        assertTrue(errors.isEmpty(), "元数据列举失败不得打 ERROR: " + errors);
        assertTrue(appender.list.stream().anyMatch(event -> event.getLevel() == Level.WARN
                        && event.getFormattedMessage().contains("[DEEP-SCAN] metadata listing failed")),
                "元数据列举失败必须落 [DEEP-SCAN] WARN 供追查 sqlState");
    }

    private static List<String> errorEvents(ListAppender<ILoggingEvent> appender) {
        return appender.list.stream()
                .filter(event -> event.getLevel() == Level.ERROR)
                .map(ILoggingEvent::getFormattedMessage)
                .collect(java.util.stream.Collectors.toList());
    }

    @Test
    void verifyConnectionNetworkFailureReportsSourceUnreachable() {
        // verify（详情抽屉「只读验证」动作）同款误译：连接不可达译 SOURCE_UNREACHABLE。
        RecordingResolver resolver = new RecordingResolver();
        resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = new InfrastructureDatabaseResourceScanner(resolver,
                mock(AliyunCloudInventoryGateway.class), null,
                Collections.singleton(new NoopVerifier()),
                (endpoint, username, password) -> {
                    throw new SQLException("Communications link failure", "08S01", 0);
                },
                Clock.fixed(NOW, ZoneOffset.UTC), null);
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .productType(InfrastructureProductType.MYSQL)
                .resourceType(InfrastructureResourceType.DATABASE).resourceName("app").build();

        InfrastructureVerificationResult result = scanner.verify(mysqlSource(), target,
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.PARTIAL, result.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_UNREACHABLE, result.getErrorCode());
    }

    @Test
    void postgresScanUsesCurrentDatabaseSchemasAndBaseTablesOnly() throws Exception {
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement database = mock(Statement.class);
        Statement schemas = mock(Statement.class);
        Statement tables = mock(Statement.class);
        Statement meta = mock(Statement.class);
        Statement columns = mock(Statement.class);
        Statement indexes = mock(Statement.class);
        when(connection.createStatement()).thenReturn(
                database, schemas, tables, meta, columns, indexes);
        ResultSet postgresDatabase = rows(new String[][]{{"appdb"}});
        ResultSet postgresSchemas = rows(new String[][]{{"public"}, {"information_schema"},
                {"pg_catalog"}, {"pg_toast_123"}});
        ResultSet postgresTables = rows(new String[][]{{"public", "orders"},
                {"information_schema", "bad1"}, {"pg_catalog", "bad2"}, {"pg_toast_123", "bad3"}});
        ResultSet noColumns = rows(new String[][]{});
        ResultSet noIndexes = rows(new String[][]{});
        when(database.executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_CURRENT_DATABASE_SQL)).thenReturn(postgresDatabase);
        when(schemas.executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_SCHEMATA_SQL)).thenReturn(postgresSchemas);
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_TABLES_SQL)).thenReturn(postgresTables);
        when(columns.executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_COLUMNS_SQL))
                .thenReturn(noColumns);
        when(indexes.executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_INDEXES_SQL))
                .thenReturn(noIndexes);
        resolver.resolved = resolved(postgresSource(), "jdbc:postgresql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);

        InfrastructureScanBatch batch = scanner.scan(postgresSource(),
                EnumSet.of(InfrastructureResourceType.DATABASE, InfrastructureResourceType.SCHEMA,
                        InfrastructureResourceType.TABLE));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals(4, batch.getResources().size());
        assertEquals(InfrastructureResourceType.INSTANCE, batch.getResources().get(0).getResourceType());
        assertEquals(InfrastructureResourceType.DATABASE, batch.getResources().get(1).getResourceType());
        assertEquals("public", batch.getResources().get(2).getResourceName());
        assertEquals("orders", batch.getResources().get(3).getResourceName());
        verify(database).executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_CURRENT_DATABASE_SQL);
        verify(schemas).executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_SCHEMATA_SQL);
        verify(tables).executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_TABLES_SQL);
        verify(connection).close();
    }

    @Test
    void missingCredentialKeepsInstanceAndDoesNotListMetadata() throws Exception {
        // 无密码连不上：仍是真实的凭据缺失（READONLY_CREDENTIAL_REQUIRED）
        InfrastructureSource source = mysqlSource();
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        resolver.resolved = resolved(source, "jdbc:mysql://db.test/app", "reader", null);
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);
        InfrastructureScanBatch batch = scanner.scan(source,
                EnumSet.of(InfrastructureResourceType.DATABASE, InfrastructureResourceType.TABLE));
        assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED,
                batch.getErrorCode());
        assertEquals(1, batch.getResources().size());
        verify(connection, never()).createStatement();
    }

    @Test
    void productionScanIgnoresVerifierRejectionPerPolicy() throws Exception {
        // 政策修订（2026-08-21）：生产带写权限账号允许元数据扫描——严格只读校验器
        // 与扫描完全解耦（零调用），扫描干净通过（无写保证=仅元数据 SELECT）。
        Connection connection = mock(Connection.class);
        Statement tables = mock(Statement.class);
        when(connection.createStatement()).thenReturn(tables);
        ResultSet schemataRows = rows(new String[][]{{"app"}});
        ResultSet tableRows = rows(new String[][]{{"app", "orders_00"}});
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_SCHEMATA_SQL))
                .thenReturn(schemataRows);
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL))
                .thenReturn(tableRows);
        ThrowingVerifier verifier = new ThrowingVerifier();
        InfrastructureSource source = productionSource();
        RecordingResolver resolver = new RecordingResolver();
        resolver.resolved = resolved(source, "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver,
                mock(AliyunCloudInventoryGateway.class), verifier, connection);

        InfrastructureScanBatch batch = scanner.scan(source,
                EnumSet.of(InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.DATABASE));

        org.junit.jupiter.api.Assertions.assertNull(batch.getErrorCode());
        assertEquals(0, verifier.invocations);
    }

    @Test
    void allFourNacosDialectsEmitInstanceBeforeMissingCredentialFailure() {
        for (InfrastructureProductType product : Arrays.asList(
                InfrastructureProductType.MYSQL, InfrastructureProductType.POLARDB_MYSQL,
                InfrastructureProductType.POSTGRESQL, InfrastructureProductType.POLARDB_POSTGRESQL)) {
            InfrastructureSource source = source(InfrastructureProviderType.NACOS, product);
            RecordingResolver resolver = new RecordingResolver();
            String url = product == InfrastructureProductType.MYSQL
                    || product == InfrastructureProductType.POLARDB_MYSQL
                    ? "jdbc:mysql://db.test/app" : "jdbc:postgresql://db.test/app";
            resolver.resolved = resolved(source, url, "reader", null);
            InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                    new NoopVerifier(), mock(Connection.class));

            InfrastructureScanBatch batch = scanner.scan(source,
                    EnumSet.of(InfrastructureResourceType.INSTANCE, InfrastructureResourceType.DATABASE));

            assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus(), product.name());
            assertEquals(InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED,
                    batch.getErrorCode(), product.name());
            assertEquals(InfrastructureResourceType.INSTANCE,
                    batch.getResources().get(0).getResourceType(), product.name());
        }
    }

    @Test
    void exactDatabaseVerifyUsesOneBoundIdentityQuery() throws Exception {
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet databaseRow = rows(new String[][]{{"app"}});
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_DATABASE_IDENTITY_SQL))
                .thenReturn(statement);
        when(statement.executeQuery()).thenReturn(databaseRow);
        resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .productType(InfrastructureProductType.MYSQL)
                .resourceType(InfrastructureResourceType.DATABASE).resourceName("app").parentPath("").build();

        InfrastructureVerificationResult result = scanner.verify(mysqlSource(), target,
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
        verify(statement).setString(1, "app");
        verify(connection, never()).createStatement();
    }

    @Test
    void qaExactMetadataVerificationUsesStandardCredentialWithoutGrantVerification() throws Exception {
        InfrastructureSource source = source(
                InfrastructureProviderType.NACOS, InfrastructureProductType.MYSQL, "qa");
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_DATABASE_IDENTITY_SQL))
                .thenReturn(statement);
        ResultSet databaseRow = rows(new String[][]{{"app"}});
        when(statement.executeQuery()).thenReturn(databaseRow);
        resolver.resolved = resolved(source, "jdbc:mysql://db.test/app", "developer", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new ThrowingVerifier(), connection);
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .productType(InfrastructureProductType.MYSQL)
                .resourceType(InfrastructureResourceType.DATABASE).resourceName("app").build();

        InfrastructureVerificationResult result = scanner.verify(source, target,
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
        verify(connection).setReadOnly(true);
        verify(statement).setString(1, "app");
    }

    @Test
    void exactMetadataVerifyRejectsWrongResourceKey() throws Exception {
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet databaseRow = rows(new String[][]{{"app"}});
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_DATABASE_IDENTITY_SQL))
                .thenReturn(statement);
        when(statement.executeQuery()).thenReturn(databaseRow);
        resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey("wrong-resource-key").productType(InfrastructureProductType.MYSQL)
                .resourceType(InfrastructureResourceType.DATABASE).resourceName("app").build();

        InfrastructureVerificationResult result = scanner.verify(mysqlSource(), target,
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.NOT_FOUND, result.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, result.getErrorCode());
    }

    @Test
    void exactDatabaseAndSchemaRejectNonEmptyParentPath() {
        InfrastructureDatabaseResourceScanner scanner = scanner(new RecordingResolver(),
                mock(AliyunCloudInventoryGateway.class), new NoopVerifier(), null);
        for (InfrastructureResourceType type : Arrays.asList(
                InfrastructureResourceType.DATABASE, InfrastructureResourceType.SCHEMA)) {
            InfrastructureSource source = type == InfrastructureResourceType.SCHEMA
                    ? postgresSource() : mysqlSource();
            InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                    .productType(source.getProductType()).resourceType(type)
                    .resourceName("app").parentPath("fake-parent").build();
            assertThrows(BizException.class, () -> scanner.verify(source, target,
                    InfrastructureVerifyScope.RESOURCE_ONLY), type.name());
        }
    }

    @Test
    void verifyRejectsTamperedSourceIdentityBeforeResolver() {
        InfrastructureSource source = mysqlSource();
        InfrastructureSource tampered = InfrastructureSource.builder()
                .sourceKey("tampered").providerType(source.getProviderType())
                .environment(source.getEnvironment()).regionId(source.getRegionId())
                .productType(source.getProductType()).registrationAlias(source.getRegistrationAlias())
                .instanceId(source.getInstanceId()).instanceName(source.getInstanceName())
                .namespaceId(source.getNamespaceId()).namespaceName(source.getNamespaceName())
                .group(source.getGroup()).dataId(source.getDataId())
                .connectionLocator(source.getConnectionLocator()).safeAttributes(source.getSafeAttributes())
                .build();
        RecordingResolver resolver = new RecordingResolver();
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), null);
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .productType(InfrastructureProductType.MYSQL)
                .resourceType(InfrastructureResourceType.INSTANCE).resourceName("nacos-db").build();

        assertThrows(BizException.class, () -> scanner.verify(tampered, target,
                InfrastructureVerifyScope.RESOURCE_ONLY));
        assertEquals(0, resolver.resolveCalls);
    }

    @Test
    void deepNacosScanRejectsMissingLocatorBeforeResolver() {
        InfrastructureSource original = mysqlSource();
        InfrastructureSource withoutLocator = InfrastructureSource.builder()
                .sourceKey(original.getSourceKey()).providerType(original.getProviderType())
                .environment(original.getEnvironment()).regionId(original.getRegionId())
                .productType(original.getProductType()).registrationAlias(original.getRegistrationAlias())
                .instanceId(original.getInstanceId()).instanceName(original.getInstanceName())
                .namespaceId(original.getNamespaceId()).namespaceName(original.getNamespaceName())
                .group(original.getGroup()).dataId(original.getDataId()).connectionLocator(null)
                .safeAttributes(original.getSafeAttributes()).build();
        RecordingResolver resolver = new RecordingResolver();
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), null);

        InfrastructureScanBatch instanceOnly = scanner.scan(withoutLocator,
                Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertEquals(InfrastructureScanStatus.SUCCESS, instanceOnly.getStatus());
        assertThrows(BizException.class, () -> scanner.scan(withoutLocator,
                Collections.singleton(InfrastructureResourceType.DATABASE)));
        assertEquals(0, resolver.resolveCalls);
    }

    @Test
    void readonlyPrefixUsesOnlyExactReviewedFields() throws Exception {
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        ResultSet schemas = rows(new String[][]{{"app"}});
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_SCHEMATA_SQL)).thenReturn(schemas);
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("roHost", "readonly.test:3306");
        fields.put("roUser", "reader");
        fields.put("credentialMode", "READ_ONLY_PREFIX");
        resolver.resolved = new ResolvedInfrastructureConnection(mysqlSource().getConnectionLocator(),
                "db", "masked", "masked", SecretState.AVAILABLE, "SUCCESS", null, fields,
                Collections.singletonMap("ro_passwd", "secret"), Collections.emptyMap());
                CapturingFactory factory = new CapturingFactory(connection);
        InfrastructureDatabaseResourceScanner scanner = new InfrastructureDatabaseResourceScanner(resolver,
                mock(AliyunCloudInventoryGateway.class), Collections.singleton(new NoopVerifier()),
                factory, Clock.fixed(NOW, ZoneOffset.UTC));

        InfrastructureScanBatch batch = scanner.scan(mysqlSource(),
                Collections.singleton(InfrastructureResourceType.DATABASE));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals("jdbc:mysql://readonly.test:3306", factory.endpoint);
        assertEquals("reader", factory.username);
        assertEquals("secret", factory.password);
    }

    @Test
    void exactTableVerifyBindsParentAndNameAndDoesNotScan() throws Exception {
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_IDENTITY_SQL)).thenReturn(statement);
        ResultSet tableRow = rows(new String[][]{{"app", "orders"}});
        when(statement.executeQuery()).thenReturn(tableRow);
        resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey(null).productType(InfrastructureProductType.MYSQL)
                .resourceType(InfrastructureResourceType.TABLE).resourceName("orders").parentPath("app").build();

        InfrastructureVerificationResult result = scanner.verify(mysqlSource(), target,
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
        verify(statement).setString(1, "app");
        verify(statement).setString(2, "orders");
        assertEquals(1, resolver.resolveCalls);
    }

    @Test
    void exactMissingSchemaIsNotFoundWithoutListQueries() throws Exception {
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.POSTGRES_SCHEMA_IDENTITY_SQL)).thenReturn(statement);
        ResultSet noSchemaRows = rows(new String[][]{});
        when(statement.executeQuery()).thenReturn(noSchemaRows);
        resolver.resolved = resolved(postgresSource(), "jdbc:postgresql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey(null).productType(InfrastructureProductType.POSTGRESQL)
                .resourceType(InfrastructureResourceType.SCHEMA).resourceName("missing").build();

        InfrastructureVerificationResult result = scanner.verify(postgresSource(), target,
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.NOT_FOUND, result.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, result.getErrorCode());
        verify(connection, never()).createStatement();
    }

    @Test
    void allLocationsVerificationIsRejectedFailClosed() {
        RecordingResolver resolver = new RecordingResolver();
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), null);
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .productType(InfrastructureProductType.MYSQL)
                .resourceType(InfrastructureResourceType.INSTANCE).resourceName("nacos-db").build();

        assertThrows(BizException.class, () -> scanner.verify(mysqlSource(), target,
                InfrastructureVerifyScope.ALL_LOCATIONS));
        assertEquals(0, resolver.resolveCalls);
    }

    @Test
    void malformedTableRowsNeverProduceTableWithoutSchema() throws Exception {
        for (InfrastructureProductType product : Arrays.asList(
                InfrastructureProductType.MYSQL, InfrastructureProductType.POSTGRESQL)) {
            InfrastructureSource source = source(InfrastructureProviderType.NACOS, product);
            RecordingResolver resolver = new RecordingResolver();
            Connection connection = mock(Connection.class);
            Statement statement = mock(Statement.class);
            when(connection.createStatement()).thenReturn(statement);
            ResultSet malformed = rows(new String[][]{{null, "orders"}});
            when(statement.executeQuery(product == InfrastructureProductType.MYSQL
                    ? InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL
                    : InfrastructureDatabaseResourceScanner.POSTGRES_TABLES_SQL)).thenReturn(malformed);
            resolver.resolved = resolved(source,
                    product == InfrastructureProductType.MYSQL
                            ? "jdbc:mysql://db.test/app" : "jdbc:postgresql://db.test/app",
                    "reader", "secret");
            InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                    new NoopVerifier(), connection);

            InfrastructureScanBatch batch = scanner.scan(source,
                    Collections.singleton(InfrastructureResourceType.TABLE));

            assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus(), product.name());
            assertEquals(InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED,
                    batch.getErrorCode(), product.name());
            assertEquals(1, batch.getResources().size(), product.name());
        }
    }

    @Test
    void duplicateMetadataRowsDoNotRemovePreviouslyScannedResources() throws Exception {
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        Statement meta = mock(Statement.class);
        Statement columns = mock(Statement.class);
        Statement indexes = mock(Statement.class);
        when(connection.createStatement()).thenReturn(statement, meta, columns, indexes);
        ResultSet duplicateRows = rows(new String[][]{{"app", "orders"}, {"app", "orders"}});
        ResultSet noColumns = rows(new String[][]{});
        ResultSet noIndexes = rows(new String[][]{});
        when(statement.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL)).thenReturn(duplicateRows);
        when(columns.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL))
                .thenReturn(noColumns);
        when(indexes.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_INDEXES_SQL))
                .thenReturn(noIndexes);
        resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);

        InfrastructureScanBatch batch = scanner.scan(mysqlSource(),
                Collections.singleton(InfrastructureResourceType.TABLE));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals(2, batch.getResources().size());
        assertEquals(InfrastructureResourceType.INSTANCE, batch.getResources().get(0).getResourceType());
        assertEquals("orders", batch.getResources().get(1).getResourceName());
    }

    @Test
    void blankStandardAndReadonlyCredentialsAreRequired() throws Exception {
        String[][] standard = {{"  ", "reader", "secret"}, {"jdbc:mysql://db.test/app", "  ", "secret"},
                {"jdbc:mysql://db.test/app", "reader", "  "}};
        for (String[] values : standard) {
            RecordingResolver resolver = new RecordingResolver();
            resolver.resolved = resolved(mysqlSource(), values[0], values[1], values[2]);
            InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                    new NoopVerifier(), mock(Connection.class));
            InfrastructureScanBatch batch = scanner.scan(mysqlSource(),
                    Collections.singleton(InfrastructureResourceType.DATABASE));
            assertEquals(InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED,
                    batch.getErrorCode());
        }
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("roHost", "  ");
        fields.put("roUser", "reader");
        fields.put("credentialMode", "READ_ONLY_PREFIX");
        RecordingResolver resolver = new RecordingResolver();
        resolver.resolved = new ResolvedInfrastructureConnection(mysqlSource().getConnectionLocator(),
                "db", "masked", "masked", SecretState.AVAILABLE, "SUCCESS", null, fields,
                Collections.singletonMap("ro_passwd", "secret"), Collections.emptyMap());
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), mock(Connection.class));
        InfrastructureScanBatch batch = scanner.scan(mysqlSource(),
                Collections.singleton(InfrastructureResourceType.DATABASE));
        assertEquals(InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED, batch.getErrorCode());
    }

    @Test
    void exactNacosInstanceVerifiesGrantOnlyAndDoesNotRunMetadataSql() throws Exception {
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey(null).productType(InfrastructureProductType.MYSQL)
                .resourceType(InfrastructureResourceType.INSTANCE).resourceName("nacos-db").build();

        InfrastructureVerificationResult result = scanner.verify(mysqlSource(), target,
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
        verify(connection, never()).createStatement();
        verify(connection, never()).prepareStatement(anyString());
    }

    @Test
    void nacosInstanceVerifyCapturesPermissionProofWithTestDomain() throws Exception {
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructurePermissionProofService proofService = mock(InfrastructurePermissionProofService.class);
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection, proofService);
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey(null).productType(InfrastructureProductType.MYSQL)
                .resourceType(InfrastructureResourceType.INSTANCE).resourceName("nacos-db").build();

        InfrastructureVerificationResult result = scanner.verify(mysqlSource(), target,
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
        verify(proofService).proveAndStore(same(resolver.resolved), eq("TEST"),
                same(connection), isNull(), eq("reader"));
    }

    @Test
    void readOnlyPrefixProofRecordsTheReadOnlyPrincipal() throws Exception {
        // 证明账号维度（20260921）：proveAndStore 末参 = 探针实际认证的账号；
        // 只读分支（含无 ro_host 回退 host 的混合形态）取 roUser，读写分支取
        // username/rwUser（读写分支由 nacosInstanceVerifyCapturesPermissionProofWithTestDomain 覆盖）。
        // 历史残留证明曾因无账号维度永久误杀。
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        resolver.resolved = readOnlyResolved(productionSource());
        InfrastructurePermissionProofService proofService = mock(InfrastructurePermissionProofService.class);
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection, proofService);
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey(null).productType(InfrastructureProductType.MYSQL)
                .resourceType(InfrastructureResourceType.INSTANCE).resourceName("nacos-db").build();

        InfrastructureVerificationResult result = scanner.verify(productionSource(), target,
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
        verify(proofService).proveAndStore(same(resolver.resolved), eq("PROD"),
                same(connection), isNull(), eq("reader"));
    }

    @Test
    void prodInstanceVerifyUsesProdDomainAndSurvivesProofCaptureFailure() {
        InfrastructureSource source = source(
                InfrastructureProviderType.NACOS, InfrastructureProductType.MYSQL, "prod");
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        resolver.resolved = resolved(source, "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructurePermissionProofService proofService = mock(InfrastructurePermissionProofService.class);
        doThrow(new IllegalStateException("synthetic proof store failure"))
                .when(proofService).proveAndStore(same(resolver.resolved), eq("PROD"),
                        same(connection), isNull(), eq("reader"));
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection, proofService);
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey(null).productType(InfrastructureProductType.MYSQL)
                .resourceType(InfrastructureResourceType.INSTANCE).resourceName("nacos-db").build();

        InfrastructureVerificationResult result = scanner.verify(source, target,
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
        verify(proofService).proveAndStore(same(resolver.resolved), eq("PROD"),
                same(connection), isNull(), eq("reader"));
    }

    @Test
    void aliyunExactInstanceUsesFindOnlyAndPreservesCase() {
        AliyunCloudInventoryGateway gateway = mock(AliyunCloudInventoryGateway.class);
        when(gateway.findInstance(
                "prod", "cn-test", InfrastructureProductType.RDS, "Rds-CaseSensitive"))
                .thenReturn(Optional.of(new CloudInfrastructureInstance(
                        "Rds-CaseSensitive", "db", "RUNNING", "8", "small", Collections.emptyMap())));
        RecordingResolver resolver = new RecordingResolver();
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, gateway, new NoopVerifier(), null);
        InfrastructureSource source = cloud(InfrastructureProductType.RDS);
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey(null).productType(InfrastructureProductType.RDS)
                .resourceType(InfrastructureResourceType.INSTANCE).resourceName("Rds-CaseSensitive").build();

        InfrastructureVerificationResult result = scanner.verify(source, target,
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
        verify(gateway).findInstance(
                "prod", "cn-test", InfrastructureProductType.RDS, "Rds-CaseSensitive");
        verify(gateway, never()).listInstances(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any());
        assertEquals(0, resolver.resolveCalls);
    }

    @Test
    void scanAbortsWithPartialWhenSourceBudgetExhausted() throws Exception {
        // T15：单源扫描超预算即中断记 PARTIAL——防单点卡死全链（产线 512MB 堆事故教训）。
        // 可控 clock 在 TABLES 查询返回时推进到预算（默认 600s）之外 → 下一检查点中断；
        // 已收资源（库列表）保留在 batch 内随 PARTIAL 入库。
        java.util.concurrent.atomic.AtomicReference<java.time.Instant> now =
                new java.util.concurrent.atomic.AtomicReference<>(NOW);
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(invocation -> now.get());
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        stubGenerationExpressionProbe(connection);
        Statement databases = mock(Statement.class);
        Statement tables = mock(Statement.class);
        when(connection.createStatement()).thenReturn(databases).thenReturn(tables);
        // rows() 内含 mock 构造——必须在 when() 开启前完成（否则 UnfinishedStubbing）
        ResultSet databaseRows = rows(new String[][]{{"app"}});
        ResultSet tableRows = rows(new String[][]{{"app", "orders"}});
        when(databases.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_SCHEMATA_SQL))
                .thenReturn(databaseRows);
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL))
                .thenAnswer(invocation -> {
                    now.set(NOW.plusSeconds(900));
                    return tableRows;
                });
        resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = new InfrastructureDatabaseResourceScanner(resolver,
                mock(AliyunCloudInventoryGateway.class), null,
                Collections.singleton(new NoopVerifier()),
                (endpoint, username, password) -> connection, clock, null);

        InfrastructureScanBatch batch = scanner.scan(mysqlSource(),
                java.util.EnumSet.of(InfrastructureResourceType.DATABASE,
                        InfrastructureResourceType.TABLE));

        assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, batch.getErrorCode());
    }

    @Test
    void scanRejectsEmptyAndUnknownResourceSetsBeforeInteraction() {
        RecordingResolver resolver = new RecordingResolver();
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), null);
        assertThrows(BizException.class, () -> scanner.scan(mysqlSource(), Collections.emptySet()));
        assertThrows(BizException.class, () -> scanner.scan(mysqlSource(),
                Collections.singleton(InfrastructureResourceType.INDEX)));
        assertEquals(0, resolver.resolveCalls);
    }

    @Test
    void databaseInstanceAttributesUseClosedValidator() {
        SafeResourceAttributeValidator validator = new SafeResourceAttributeValidator();
        for (InfrastructureProductType product : Arrays.asList(
                InfrastructureProductType.MYSQL, InfrastructureProductType.POLARDB_MYSQL,
                InfrastructureProductType.POSTGRESQL, InfrastructureProductType.POLARDB_POSTGRESQL)) {
            assertTrue(validator.validate(product, InfrastructureResourceType.INSTANCE,
                    Collections.emptyMap()).isEmpty());
            assertThrows(BizException.class, () -> validator.validate(product,
                    InfrastructureResourceType.INSTANCE,
                    Collections.singletonMap("unknown", "x")));
        }

        InfrastructureSource original = mysqlSource();
        InfrastructureSource unsafe = InfrastructureSource.builder()
                .sourceKey(original.getSourceKey()).providerType(original.getProviderType())
                .environment(original.getEnvironment()).regionId(original.getRegionId())
                .productType(original.getProductType()).registrationAlias(original.getRegistrationAlias())
                .instanceId(original.getInstanceId()).instanceName(original.getInstanceName())
                .namespaceId(original.getNamespaceId()).namespaceName(original.getNamespaceName())
                .group(original.getGroup()).dataId(original.getDataId())
                .connectionLocator(original.getConnectionLocator())
                .safeAttributes(Collections.singletonMap("unknown", "x")).build();
        RecordingResolver resolver = new RecordingResolver();
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), null);
        assertThrows(BizException.class, () -> scanner.scan(unsafe,
                Collections.singleton(InfrastructureResourceType.INSTANCE)));
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .productType(InfrastructureProductType.MYSQL)
                .resourceType(InfrastructureResourceType.DATABASE).resourceName("app").build();
        assertThrows(BizException.class, () -> scanner.verify(unsafe, target,
                InfrastructureVerifyScope.RESOURCE_ONLY));
        assertEquals(0, resolver.resolveCalls);
    }

    @Test
    void databasePanelsReturnStatusSummaryAndTopTables() throws Exception {
        // 第十六轮：DATABASE 实时面（实例状态 KV + 库汇总 + 库表体量子表）
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver,
                mock(AliyunCloudInventoryGateway.class), new NoopVerifier(), connection);

        PreparedStatement statusStmt = mock(PreparedStatement.class);
        ResultSet statusRs = mock(ResultSet.class);
        when(connection.prepareStatement(org.mockito.ArgumentMatchers
                .contains("SHOW GLOBAL STATUS"))).thenReturn(statusStmt);
        when(statusStmt.executeQuery()).thenReturn(statusRs);
        when(statusRs.next()).thenReturn(true, true, false);
        when(statusRs.getString(1)).thenReturn("Threads_connected", "Uptime");
        when(statusRs.getString(2)).thenReturn("7", "864000");

        Statement versionStmt = mock(Statement.class);
        ResultSet versionRs = mock(ResultSet.class);
        when(connection.createStatement()).thenReturn(versionStmt);
        when(versionStmt.executeQuery("SELECT VERSION()")).thenReturn(versionRs);
        when(versionRs.next()).thenReturn(true);
        when(versionRs.getString(1)).thenReturn("8.0.36");

        PreparedStatement summaryStmt = mock(PreparedStatement.class);
        ResultSet summaryRs = mock(ResultSet.class);
        when(connection.prepareStatement(org.mockito.ArgumentMatchers
                .contains("SUM(data_length)"))).thenReturn(summaryStmt);
        when(summaryStmt.executeQuery()).thenReturn(summaryRs);
        when(summaryRs.next()).thenReturn(true);
        when(summaryRs.getLong(1)).thenReturn(2L);
        when(summaryRs.getLong(2)).thenReturn(1536L);
        when(summaryRs.getLong(3)).thenReturn(512L);

        PreparedStatement tablesStmt = mock(PreparedStatement.class);
        ResultSet tablesRs = mock(ResultSet.class);
        when(connection.prepareStatement(org.mockito.ArgumentMatchers
                .contains("ORDER BY (data_length + index_length) DESC"))).thenReturn(tablesStmt);
        when(tablesStmt.executeQuery()).thenReturn(tablesRs);
        when(tablesRs.next()).thenReturn(true, true, false);
        when(tablesRs.getObject(1)).thenReturn("orders", "users");
        when(tablesRs.getString(2)).thenReturn("12", "3");
        when(tablesRs.getLong(3)).thenReturn(1024L, 512L);
        when(tablesRs.getLong(4)).thenReturn(512L, 256L);

        InfrastructureResourcePanelVO panels = scanner.databaseDetailPanels(
                mysqlSource(), databaseTarget(InfrastructureProductType.MYSQL));

        assertEquals(3, panels.getSections().size());
        InfrastructureResourcePanelVO.Section status = panels.getSections().get(0);
        Map<String, String> kv = new LinkedHashMap<>();
        status.getEntries().forEach(entry -> kv.put(entry.getLabel(), entry.getValue()));
        assertEquals("8.0.36", kv.get("数据库版本"));
        assertEquals("10 天", kv.get("运行天数"));
        assertEquals("7", kv.get("当前连接数"));
        InfrastructureResourcePanelVO.Section summary = panels.getSections().get(1);
        assertEquals("1.5 KiB", summary.getEntries().get(1).getValue());
        InfrastructureResourcePanelVO.Section tables = panels.getSections().get(2);
        assertEquals(java.util.Arrays.asList("orders", "12", "1.0 KiB", "512 B", "1.5 KiB"),
                tables.getRows().get(0));
        assertEquals("行数为存储引擎/统计器估算值", tables.getNote());
    }

    @Test
    void databasePanelsRejectNonDatabaseTarget() {
        RecordingResolver resolver = new RecordingResolver();
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver,
                mock(AliyunCloudInventoryGateway.class), new NoopVerifier(), null);
        // TABLE target 不是面板对象：INVALID_REQUEST，不触连接
        assertThrows(BizException.class, () -> scanner.databaseDetailPanels(
                mysqlSource(), tableTarget(InfrastructureProductType.MYSQL)));
        assertEquals(0, resolver.resolveCalls);
    }

    // ── 2026-11-21 波9 W-J3：SCHEMA / INSTANCE 面板 ───────────────────────────

    @Test
    void schemaPanelsListTablesUnderSchemaWithCounts() throws Exception {
        // PG 系 SCHEMA 实时面：概览 KV（表数/行数/体量）+ 表体量子表
        // （pg_stat_user_tables 按 schema 收窄，与库面板同款数据面）
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        resolver.resolved = resolved(postgresSource(),
                "jdbc:postgresql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver,
                mock(AliyunCloudInventoryGateway.class), new NoopVerifier(), connection);

        PreparedStatement aggregateStmt = mock(PreparedStatement.class);
        ResultSet aggregateRs = mock(ResultSet.class);
        when(connection.prepareStatement(org.mockito.ArgumentMatchers
                .contains("coalesce(sum(n_live_tup)"))).thenReturn(aggregateStmt);
        when(aggregateStmt.executeQuery()).thenReturn(aggregateRs);
        when(aggregateRs.next()).thenReturn(true);
        when(aggregateRs.getLong(1)).thenReturn(2L);
        when(aggregateRs.getLong(2)).thenReturn(15L);
        when(aggregateRs.getLong(3)).thenReturn(2048L);

        PreparedStatement tablesStmt = mock(PreparedStatement.class);
        ResultSet tablesRs = mock(ResultSet.class);
        when(connection.prepareStatement(org.mockito.ArgumentMatchers
                .contains("FROM pg_stat_user_tables WHERE schemaname = ? "
                        + "ORDER BY pg_total_relation_size"))).thenReturn(tablesStmt);
        when(tablesStmt.executeQuery()).thenReturn(tablesRs);
        when(tablesRs.next()).thenReturn(true, true, false);
        when(tablesRs.getString(1)).thenReturn("orders", "users");
        when(tablesRs.getString(2)).thenReturn("12", "3");
        when(tablesRs.getLong(3)).thenReturn(1536L, 512L);

        InfrastructureResourcePanelVO panels = scanner.schemaDetailPanels(
                postgresSource(), schemaTarget(InfrastructureProductType.POSTGRESQL));

        assertEquals("DATABASE_SCHEMA", panels.getPanelKind());
        assertEquals(2, panels.getSections().size());
        InfrastructureResourcePanelVO.Section overview = panels.getSections().get(0);
        Map<String, String> kv = new LinkedHashMap<>();
        overview.getEntries().forEach(entry -> kv.put(entry.getLabel(), entry.getValue()));
        assertEquals("2", kv.get("表数量"));
        assertEquals("15", kv.get("行数（估算）"));
        assertEquals("2.0 KiB", kv.get("总体量（含索引）"));
        InfrastructureResourcePanelVO.Section tables = panels.getSections().get(1);
        assertEquals(Arrays.asList("orders", "12", "1.5 KiB"), tables.getRows().get(0));
        assertEquals(Arrays.asList("users", "3", "512 B"), tables.getRows().get(1));
        assertEquals("行数为存储引擎/统计器估算值", tables.getNote());
    }

    @Test
    void schemaPanelsRejectMysqlProductWhichHasNoSchemaResource() {
        // MySQL 系无 SCHEMA 资源类型：INVALID_REQUEST 且不触连接（fail-closed）
        RecordingResolver resolver = new RecordingResolver();
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver,
                mock(AliyunCloudInventoryGateway.class), new NoopVerifier(), null);
        assertThrows(BizException.class, () -> scanner.schemaDetailPanels(
                mysqlSource(), schemaTarget(InfrastructureProductType.MYSQL)));
        assertEquals(0, resolver.resolveCalls);
    }

    @Test
    void instancePanelsReturnVersionAndConnectionCounts() throws Exception {
        // MySQL 实例面板：SHOW GLOBAL STATUS 精选 + VERSION()（与 DATABASE 面板
        // 实例状态节同款查询——INSTANCE 是六系 scanner 都产的资源类型）
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        resolver.resolved = resolved(mysqlSource(),
                "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver,
                mock(AliyunCloudInventoryGateway.class), new NoopVerifier(), connection);

        PreparedStatement statusStmt = mock(PreparedStatement.class);
        ResultSet statusRs = mock(ResultSet.class);
        when(connection.prepareStatement(org.mockito.ArgumentMatchers
                .contains("SHOW GLOBAL STATUS"))).thenReturn(statusStmt);
        when(statusStmt.executeQuery()).thenReturn(statusRs);
        when(statusRs.next()).thenReturn(true, true, false);
        when(statusRs.getString(1)).thenReturn("Threads_connected", "Uptime");
        when(statusRs.getString(2)).thenReturn("7", "864000");

        Statement versionStmt = mock(Statement.class);
        ResultSet versionRs = mock(ResultSet.class);
        when(connection.createStatement()).thenReturn(versionStmt);
        when(versionStmt.executeQuery("SELECT VERSION()")).thenReturn(versionRs);
        when(versionRs.next()).thenReturn(true);
        when(versionRs.getString(1)).thenReturn("8.0.36");

        InfrastructureResourcePanelVO panels = scanner.instanceDetailPanels(
                mysqlSource(), instanceTarget(InfrastructureProductType.MYSQL));

        assertEquals("DATABASE_INSTANCE", panels.getPanelKind());
        assertEquals(1, panels.getSections().size());
        Map<String, String> kv = new LinkedHashMap<>();
        panels.getSections().get(0).getEntries()
                .forEach(entry -> kv.put(entry.getLabel(), entry.getValue()));
        assertEquals("nacos-db", kv.get("实例"), "实例名=instanceId（资源坐标本体）");
        assertEquals("8.0.36", kv.get("数据库版本"));
        assertEquals("10 天", kv.get("运行天数"));
        assertEquals("7", kv.get("当前连接数"));
    }

    @Test
    void instancePanelsRejectNonInstanceTarget() {
        RecordingResolver resolver = new RecordingResolver();
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver,
                mock(AliyunCloudInventoryGateway.class), new NoopVerifier(), null);
        assertThrows(BizException.class, () -> scanner.instanceDetailPanels(
                mysqlSource(), databaseTarget(InfrastructureProductType.MYSQL)));
        assertEquals(0, resolver.resolveCalls);
    }

    private static InfrastructureVerificationTarget databaseTarget(
            InfrastructureProductType productType) {
        return InfrastructureVerificationTarget.builder()
                .resourceKey(String.join("", Collections.nCopies(64, "a")))
                .productType(productType)
                .resourceType(InfrastructureResourceType.DATABASE)
                .resourceName("app")
                .parentPath(null)
                .build();
    }

    /** 2026-11-21 波9 W-J3：SCHEMA 面板 target（PG 系——schema 名即资源名，无父路径）。 */
    private static InfrastructureVerificationTarget schemaTarget(
            InfrastructureProductType productType) {
        return InfrastructureVerificationTarget.builder()
                .resourceKey(String.join("", Collections.nCopies(64, "s")))
                .productType(productType)
                .resourceType(InfrastructureResourceType.SCHEMA)
                .resourceName("app_schema")
                .parentPath(null)
                .build();
    }

    /** 2026-11-21 波9 W-J3：INSTANCE 面板 target（resourceName=instanceId，扫描产出的坐标本体）。 */
    private static InfrastructureVerificationTarget instanceTarget(
            InfrastructureProductType productType) {
        return InfrastructureVerificationTarget.builder()
                .resourceKey(String.join("", Collections.nCopies(64, "i")))
                .productType(productType)
                .resourceType(InfrastructureResourceType.INSTANCE)
                .resourceName("nacos-db")
                .parentPath(null)
                .build();
    }

    @Test
    void structureUnchangedSecondScanSkipsColumnIndexEnumeration() throws Exception {
        // 2026-09-14 GC 治理：DDL 信号（结构签名）未变的第二轮扫描必须跳过 columns/indexes
        // 重枚举（产线每轮 ~26 万资源对象的分配洪水是 Full GC 死亡螺旋根因），
        // 目录内容与结构指纹保持一致，结构快照只在第一轮落库。
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement tables = mock(Statement.class);
        Statement meta = mock(Statement.class);
        Statement columns = mock(Statement.class);
        Statement indexes = mock(Statement.class);
        when(connection.createStatement()).thenReturn(tables, meta, columns, indexes,
                tables, meta);
        ResultSet tablesRound1 = rows(new String[][]{{"app", "orders"}, {"app", "users"}});
        ResultSet tablesRound2 = rows(new String[][]{{"app", "orders"}, {"app", "users"}});
        // 第二轮 update_time 变化（MySQL 8.0 DML 会刷新它，非 DDL 信号）——不得打断签名命中。
        ResultSet metaRound1 = metaRows();
        ResultSet metaRound2 = metaRowsRound2();
        ResultSet columnRound1 = columnRows();
        ResultSet indexRound1 = indexRows();
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL))
                .thenReturn(tablesRound1, tablesRound2);
        when(meta.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_META_SQL))
                .thenReturn(metaRound1, metaRound2);
        when(columns.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL))
                .thenReturn(columnRound1);
        when(indexes.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_INDEXES_SQL))
                .thenReturn(indexRound1);
        resolver.resolved = resolved(
                mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        CountingSnapshotSink sink = new CountingSnapshotSink();
        MutableClock clock = new MutableClock();
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection, sink, clock, 1800);
        List<InfrastructureScanProgress> secondProgress = new ArrayList<>();

        InfrastructureScanBatch first = scanner.scan(
                mysqlSource(), Collections.singleton(InfrastructureResourceType.TABLE));
        InfrastructureScanBatch second = scanner.scan(
                mysqlSource(), Collections.singleton(InfrastructureResourceType.TABLE),
                secondProgress::add);

        assertEquals(InfrastructureScanStatus.SUCCESS, first.getStatus());
        assertEquals(InfrastructureScanStatus.SUCCESS, second.getStatus());
        verify(columns, times(1)).executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL);
        verify(indexes, times(1)).executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_INDEXES_SQL);
        assertEquals(resource(first, "orders").getStructureFingerprint(),
                resource(second, "orders").getStructureFingerprint());
        assertEquals(resource(first, "users").getSafeAttributes(),
                resource(second, "users").getSafeAttributes());
        assertTrue(secondProgress.stream().anyMatch(event ->
                        "READ_STRUCTURE".equals(event.getStage())
                                && "SKIPPED".equals(event.getStatus())),
                "第二轮必须报告 READ_STRUCTURE:SKIPPED");
        assertEquals(2, sink.collected.size(), () -> "collected=" + sink.collected);
    }

    @Test
    void manualRefreshBypassesStructureSkipCache() throws Exception {
        // 2026-11-24「刷新不出最新结果」：手动刷新（4 参 scan，bypassReuseCaches=true）
        // 即使结构签名未变也必须重枚举列/索引——否则新建索引等结构细节最多等 TTL
        // （默认 1800s），用户按了刷新却看不到变化。自动扫描仍走 3 参继续跳过。
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement tables = mock(Statement.class);
        Statement meta = mock(Statement.class);
        Statement columns = mock(Statement.class);
        Statement indexes = mock(Statement.class);
        when(connection.createStatement()).thenReturn(tables, meta, columns, indexes,
                tables, meta, columns, indexes);
        ResultSet tablesRound1 = rows(new String[][]{{"app", "orders"}, {"app", "users"}});
        ResultSet tablesRound2 = rows(new String[][]{{"app", "orders"}, {"app", "users"}});
        ResultSet metaRound1 = metaRows();
        ResultSet metaRound2 = metaRowsRound2();
        ResultSet columnRound1 = columnRows();
        ResultSet columnRound2 = columnRows();
        ResultSet indexRound1 = indexRows();
        ResultSet indexRound2 = indexRows();
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL))
                .thenReturn(tablesRound1, tablesRound2);
        when(meta.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_META_SQL))
                .thenReturn(metaRound1, metaRound2);
        when(columns.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL))
                .thenReturn(columnRound1, columnRound2);
        when(indexes.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_INDEXES_SQL))
                .thenReturn(indexRound1, indexRound2);
        resolver.resolved = resolved(
                mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection, new CountingSnapshotSink(),
                new MutableClock(), 1800);

        scanner.scan(mysqlSource(), Collections.singleton(InfrastructureResourceType.TABLE));
        InfrastructureScanBatch forced = scanner.scan(
                mysqlSource(), Collections.singleton(InfrastructureResourceType.TABLE),
                ignored -> { }, true);

        assertEquals(InfrastructureScanStatus.SUCCESS, forced.getStatus());
        verify(columns, times(2)).executeQuery(
                InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL);
        verify(indexes, times(2)).executeQuery(
                InfrastructureDatabaseResourceScanner.MYSQL_INDEXES_SQL);
    }

    @Test
    void structureSignatureChangeTriggersPerTableRescan() throws Exception {
        // DDL 信号变化（表注释变更）→ 行级信号 diff 命中该表 → 表级增量：
        // 只对该表走单表列/索引查询（round1 的 bulk 枚举不再重复），注释刷新可见。
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement tables = mock(Statement.class);
        Statement meta = mock(Statement.class);
        Statement columns = mock(Statement.class);
        Statement indexes = mock(Statement.class);
        Statement scanColumns = mock(Statement.class);
        Statement scanIndexes = mock(Statement.class);
        when(connection.createStatement()).thenReturn(tables, meta, columns, indexes,
                tables, meta);
        ResultSet tablesRound1 = rows(new String[][]{{"app", "orders"}});
        ResultSet tablesRound2 = rows(new String[][]{{"app", "orders"}});
        ResultSet metaRound1 = metaRows("订单主表");
        ResultSet metaRound2 = metaRows("订单主表(改)");
        ResultSet columnRound1 = columnRows();
        ResultSet indexRound1 = indexRows();
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL))
                .thenReturn(tablesRound1, tablesRound2);
        when(meta.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_META_SQL))
                .thenReturn(metaRound1, metaRound2);
        when(columns.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL))
                .thenReturn(columnRound1);
        when(indexes.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_INDEXES_SQL))
                .thenReturn(indexRound1);
        PreparedStatement scanColumnsQuery = scanColumnsStatement();
        PreparedStatement scanIndexesQuery = scanIndexesStatement();
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_SCAN_COLUMNS_SQL))
                .thenReturn(scanColumnsQuery);
        when(connection.prepareStatement(InfrastructureDatabaseResourceScanner.MYSQL_TABLE_SCAN_INDEXES_SQL))
                .thenReturn(scanIndexesQuery);
        resolver.resolved = resolved(
                mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection, new CountingSnapshotSink(),
                new MutableClock(), 1800);

        scanner.scan(mysqlSource(), Collections.singleton(InfrastructureResourceType.TABLE));
        InfrastructureScanBatch second = scanner.scan(
                mysqlSource(), Collections.singleton(InfrastructureResourceType.TABLE));

        assertEquals(InfrastructureScanStatus.SUCCESS, second.getStatus());
        // round2 走表级增量：bulk 列/索引枚举不再执行
        verify(columns, times(1)).executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL);
        verify(indexes, times(1)).executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_INDEXES_SQL);
        assertEquals("订单主表(改)", resource(second, "orders").getSafeAttributes().get("tableComment"));
    }

    private static PreparedStatement scanColumnsStatement() throws Exception {
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet rs = rows(new String[][]{{"app", "orders", "1", "id", "bigint", null, "19", "0",
                "NO", "auto_increment", ""}});
        when(statement.executeQuery()).thenReturn(rs);
        return statement;
    }

    private static PreparedStatement scanIndexesStatement() throws Exception {
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet rs = rows(new String[][]{{"app", "orders", "PRIMARY", "0", "1", "id", null}});
        when(statement.executeQuery()).thenReturn(rs);
        return statement;
    }

    @Test
    void structureSkipTtlExpiryForcesFullRescan() throws Exception {
        // TTL 兜底：签名虽未变，超过 skip TTL 后必须全量重扫一次（防 MySQL INPLACE DDL
        // 不更新 create_time 的极端 staleness）。
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement tables = mock(Statement.class);
        Statement meta = mock(Statement.class);
        Statement columns = mock(Statement.class);
        Statement indexes = mock(Statement.class);
        when(connection.createStatement()).thenReturn(tables, meta, columns, indexes,
                tables, meta, columns, indexes);
        ResultSet tablesRound1 = rows(new String[][]{{"app", "orders"}});
        ResultSet tablesRound2 = rows(new String[][]{{"app", "orders"}});
        ResultSet metaRound1 = metaRows();
        ResultSet metaRound2 = metaRows();
        ResultSet columnRound1 = columnRows();
        ResultSet columnRound2 = columnRows();
        ResultSet indexRound1 = indexRows();
        ResultSet indexRound2 = indexRows();
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL))
                .thenReturn(tablesRound1, tablesRound2);
        when(meta.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_META_SQL))
                .thenReturn(metaRound1, metaRound2);
        when(columns.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL))
                .thenReturn(columnRound1, columnRound2);
        when(indexes.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_INDEXES_SQL))
                .thenReturn(indexRound1, indexRound2);
        resolver.resolved = resolved(
                mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        MutableClock clock = new MutableClock();
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection, new CountingSnapshotSink(),
                clock, 1800);

        scanner.scan(mysqlSource(), Collections.singleton(InfrastructureResourceType.TABLE));
        // TTL 带按源散列抖动（0..ttl 追加），最大有效周期 = 2×ttl；越过上界必全量
        clock.advanceSeconds(2L * 1800 + 1);
        InfrastructureScanBatch second = scanner.scan(
                mysqlSource(), Collections.singleton(InfrastructureResourceType.TABLE));

        assertEquals(InfrastructureScanStatus.SUCCESS, second.getStatus());
        verify(columns, times(2)).executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL);
        verify(indexes, times(2)).executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_INDEXES_SQL);
    }

    private static ResultSet metaRows() throws Exception {
        return metaRows("订单主表");
    }

    /** DML 噪声场景：update_time 逐轮变化（MySQL 8.0 行为），签名必须不受影响。 */
    private static ResultSet metaRowsRound2() throws Exception {
        return rows(new String[][]{
                {"app", "orders", "BASE TABLE", "InnoDB", "128000",
                        "2026-08-01 10:00:00.0", "订单主表", "3000001", "utf8mb4_0900_ai_ci",
                        "128000", "2026-09-14 19:30:00"},
                {"app", "users", "BASE TABLE", "InnoDB", "5",
                        "2026-08-01 10:00:00.0", null, "1", "utf8mb4_0900_ai_ci",
                        "16", "2026-09-14 19:31:00"}
        });
    }

    private static ResultSet metaRows(String comment) throws Exception {
        return rows(new String[][]{
                {"app", "orders", "BASE TABLE", "InnoDB", "128000",
                        "2026-08-01 10:00:00.0", comment, "3000001", "utf8mb4_0900_ai_ci",
                        "128000", "2026-08-05 12:00:00"},
                {"app", "users", "BASE TABLE", "InnoDB", "5",
                        "2026-08-01 10:00:00.0", null, "1", "utf8mb4_0900_ai_ci",
                        "16", null}
        });
    }

    private static ResultSet columnRows() throws Exception {
        return rows(new String[][]{
                {"app", "orders", "1", "id", "bigint", null, "19", "0", "NO", "auto_increment", ""},
                {"app", "users", "1", "id", "bigint", null, "19", "0", "NO", "", ""}
        });
    }

    private static ResultSet indexRows() throws Exception {
        return rows(new String[][]{
                {"app", "orders", "PRIMARY", "0", "1", "id", null},
                {"app", "users", "PRIMARY", "0", "1", "id", null}
        });
    }

    /** 结构快照计数桩：命中路径不得重复落快照。 */
    private static final class CountingSnapshotSink implements StructureSnapshotSink {
        final List<String> collected = new ArrayList<>();

        @Override
        public void collect(InfrastructureSource source, String resourceKey,
                            DatabaseTableStructureFingerprint fingerprint,
                            Instant capturedAt) {
            collected.add(resourceKey);
        }

        @Override
        public void flush() {
        }
    }

    /** 可推进时钟：驱动 TTL 过期场景。 */
    private static final class MutableClock extends Clock {
        private Instant now = NOW;

        void advanceSeconds(long seconds) {
            now = now.plusSeconds(seconds);
        }

        @Override
        public java.time.ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void persistedSignatureLetsFreshScannerSkipFirstRoundAfterRestart() throws Exception {
        // 2026-09-14 GC 治理（持久化）：签名落 PG 后，重启/发版的新扫描器实例首轮即命中，
        // 消灭「重启后全源全量枚举」的分配风暴（高吞吐宿主重启窗口的 Full GC 压力来源）。
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement tables = mock(Statement.class);
        Statement meta = mock(Statement.class);
        Statement columns = mock(Statement.class);
        Statement indexes = mock(Statement.class);
        when(connection.createStatement()).thenReturn(tables, meta, columns, indexes,
                tables, meta, columns, indexes);
        // rows() 助手的 next() 计数器跨轮单调——两次启动必须各配全新 ResultSet
        ResultSet tablesRound1 = rows(new String[][]{{"app", "orders"}});
        ResultSet tablesRound2 = rows(new String[][]{{"app", "orders"}});
        ResultSet metaRound1 = metaRows();
        ResultSet metaRound2 = metaRows();
        ResultSet columnRound1 = columnRows();
        ResultSet columnRound2 = columnRows();
        ResultSet indexRound1 = indexRows();
        ResultSet indexRound2 = indexRows();
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL))
                .thenReturn(tablesRound1, tablesRound2);
        when(meta.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_META_SQL))
                .thenReturn(metaRound1, metaRound2);
        when(columns.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL))
                .thenReturn(columnRound1, columnRound2);
        when(indexes.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_INDEXES_SQL))
                .thenReturn(indexRound1, indexRound2);
        resolver.resolved = resolved(
                mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InMemoryStructureSignatureStore store = new InMemoryStructureSignatureStore();
        MutableClock clock = new MutableClock();
        InfrastructureDatabaseResourceScanner firstBoot = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection, null, store, clock, 1800);

        firstBoot.scan(mysqlSource(), Collections.singleton(InfrastructureResourceType.TABLE));
        verify(columns, times(1)).executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL);

        // 「重启」：新扫描器实例（空内存缓存），签名仓已持久化上一轮成果
        InfrastructureDatabaseResourceScanner restartedBoot = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection, null, store, clock, 1800);
        List<InfrastructureScanProgress> progress = new ArrayList<>();
        InfrastructureScanBatch batch = restartedBoot.scan(
                mysqlSource(), Collections.singleton(InfrastructureResourceType.TABLE),
                progress::add);

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        // 新实例首轮即跳过：columns/indexes 未被再次触碰
        verify(columns, times(1)).executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL);
        verify(indexes, times(1)).executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_INDEXES_SQL);
        assertTrue(progress.stream().anyMatch(event ->
                        "READ_STRUCTURE".equals(event.getStage())
                                && "SKIPPED".equals(event.getStatus())),
                "重启后首轮必须报告 READ_STRUCTURE:SKIPPED");
    }

    @Test
    void fullEnumerationFailureDegradesToCachedFingerprints() throws Exception {
        // 2026-09-23 巨源枚举降级：3.7 万表实例的全量列/索引枚举被网络掐断
        // （08S01 Communications link failure，产线 2021f4bf 源连日 PARTIAL 实证）
        // 时，整源颗粒无收、目录停摆——降级复用上一轮缓存指纹完成投影，
        // 且不落新签名（下一轮仍判签名变化自动重试全量枚举）。
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement tables = mock(Statement.class);
        Statement meta = mock(Statement.class);
        Statement columns = mock(Statement.class);
        // rows() 内含 mock 构造——必须在 when() 开启前完成（否则 UnfinishedStubbing）
        ResultSet tablesRows = rows(new String[][]{{"app", "orders"}, {"app", "users"}});
        ResultSet metaRows = metaRows();
        ResultSet columnRows = columnRows();
        when(connection.createStatement()).thenReturn(tables, meta, columns);
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_SQL))
                .thenReturn(tablesRows);
        when(meta.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_TABLES_META_SQL))
                .thenReturn(metaRows);
        when(columns.executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL))
                .thenThrow(new SQLException("Communications link failure", "08S01", 0));
        resolver.resolved = resolved(
                mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        // 预置签名仓：条目签名 ≠ 本轮探针签名 → 走全量枚举分支（cacheKey 含源指纹
        // 不可预计算，桩对任意 key 放回同一条目）
        InMemoryStructureSignatureStore store = new InMemoryStructureSignatureStore();
        // cachedStructureScan 准入要求指纹表非空；键与真实 tableKey 的对齐交给降级路径 retainAll
        Map<String, String> cachedFingerprints = new HashMap<>();
        cachedFingerprints.put("seed-a", "sha-a");
        cachedFingerprints.put("seed-b", "sha-b");
        store.seedForAnyKey(new StructureSignatureStore.StoredStructureSignature(
                "stale-sig-0001", NOW, cachedFingerprints));
        InfrastructureDatabaseResourceScanner boot = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection, null, store, new MutableClock(), 1800);

        List<InfrastructureScanProgress> progress = new ArrayList<>();
        InfrastructureScanBatch batch = boot.scan(
                mysqlSource(), Collections.singleton(InfrastructureResourceType.TABLE),
                progress::add);

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals(2, batch.getResources().stream().filter(
                        resource -> resource.getResourceType()
                                == InfrastructureResourceType.TABLE).count(),
                "降级轮必须照常投影出 2 条 TABLE 行（逻辑名重分类得以发生）");
        assertTrue(progress.stream().anyMatch(event ->
                        "READ_STRUCTURE".equals(event.getStage())
                                && "DEGRADED".equals(event.getStatus())),
                "降级轮必须报告 READ_STRUCTURE:DEGRADED");
        verify(columns, times(1)).executeQuery(InfrastructureDatabaseResourceScanner.MYSQL_COLUMNS_SQL);
    }

    @Test
    void pgFullEnumerationFailureDegradesToCachedFingerprints() throws Exception {
        // 2026-09-23 巨源枚举降级（PG 同型）：PG 源全量列/索引枚举被网络掐断时同样
        // 降级复用缓存指纹完成投影，巨源目录不再因单次通信故障整源停摆。
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement tables = mock(Statement.class);
        Statement meta = mock(Statement.class);
        Statement columns = mock(Statement.class);
        ResultSet tablesRows = rows(new String[][]{{"public", "orders"}, {"public", "users"}});
        ResultSet metaRows = rows(new String[][]{
                {"public", "orders", "r", "120000"},
                {"public", "users", "r", "5"}
        });
        ResultSet columnRows = rows(new String[][]{});
        when(connection.createStatement()).thenReturn(tables, meta, columns);
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_TABLES_SQL))
                .thenReturn(tablesRows);
        when(meta.executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_TABLES_META_SQL))
                .thenReturn(metaRows);
        when(columns.executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_COLUMNS_SQL))
                .thenThrow(new SQLException("Communications link failure", "08S01", 0));
        resolver.resolved = resolved(
                postgresSource(), "jdbc:postgresql://db.test/app", "reader", "secret");
        InMemoryStructureSignatureStore store = new InMemoryStructureSignatureStore();
        Map<String, String> cachedFingerprints = new HashMap<>();
        cachedFingerprints.put("seed-a", "sha-a");
        cachedFingerprints.put("seed-b", "sha-b");
        store.seedForAnyKey(new StructureSignatureStore.StoredStructureSignature(
                "stale-sig-0001", NOW, cachedFingerprints));
        InfrastructureDatabaseResourceScanner boot = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection, null, store, new MutableClock(), 1800);

        List<InfrastructureScanProgress> progress = new ArrayList<>();
        InfrastructureScanBatch batch = boot.scan(
                postgresSource(), Collections.singleton(InfrastructureResourceType.TABLE),
                progress::add);

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals(2, batch.getResources().stream().filter(
                        resource -> resource.getResourceType()
                                == InfrastructureResourceType.TABLE).count(),
                "PG 降级轮必须照常投影出 2 条 TABLE 行");
        assertTrue(progress.stream().anyMatch(event ->
                        "READ_STRUCTURE".equals(event.getStage())
                                && "DEGRADED".equals(event.getStatus())),
                "PG 降级轮必须报告 READ_STRUCTURE:DEGRADED");
        verify(columns, times(1)).executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_COLUMNS_SQL);
    }

    /** 结构签名持久化桩：模拟 scan_state 跨重启存储。 */
    private static final class InMemoryStructureSignatureStore implements StructureSignatureStore {
        private final Map<String, StoredStructureSignature> entries = new HashMap<>();
        private StoredStructureSignature seededForAnyKey;

        /** 测试播种：cacheKey 含源指纹不可预计算，对任意 key 放回同一条目。 */
        void seedForAnyKey(StoredStructureSignature entry) {
            this.seededForAnyKey = entry;
        }

        @Override
        public void save(String sourceKey, String signatureSha,
                         Map<String, String> fingerprintShaByKey, Instant fullScanAt) {
            entries.put(sourceKey, new StoredStructureSignature(
                    signatureSha, fullScanAt, fingerprintShaByKey));
        }

        @Override
        public StoredStructureSignature load(String sourceKey) {
            StoredStructureSignature entry = entries.get(sourceKey);
            return entry != null ? entry : seededForAnyKey;
        }
    }

    private static InfrastructureDatabaseResourceScanner scanner(
            RecordingResolver resolver, AliyunCloudInventoryGateway gateway,
            ReadOnlyCredentialVerifier verifier, Connection connection,
            StructureSnapshotSink sink, StructureSignatureStore store, Clock clock,
            int skipTtlSeconds) {
        return scanner(resolver, gateway, verifier, connection, sink, store, clock,
                skipTtlSeconds, 5000);
    }

    private static InfrastructureDatabaseResourceScanner scanner(
            RecordingResolver resolver, AliyunCloudInventoryGateway gateway,
            ReadOnlyCredentialVerifier verifier, Connection connection,
            StructureSnapshotSink sink, StructureSignatureStore store, Clock clock,
            int skipTtlSeconds, int structureMaxTables) {
        stubGenerationExpressionProbe(connection);
        return new InfrastructureDatabaseResourceScanner(resolver, gateway, null,
                Collections.singleton(verifier),
                (endpoint, username, password) -> connection == null
                        ? mock(Connection.class) : connection,
                clock, null, sink, 600, skipTtlSeconds, store, structureMaxTables);
    }

    private static InfrastructureDatabaseResourceScanner scanner(
            RecordingResolver resolver, AliyunCloudInventoryGateway gateway,
            ReadOnlyCredentialVerifier verifier, Connection connection,
            StructureSnapshotSink sink, Clock clock, int skipTtlSeconds) {
        stubGenerationExpressionProbe(connection);
        return new InfrastructureDatabaseResourceScanner(resolver, gateway, null,
                Collections.singleton(verifier),
                (endpoint, username, password) -> connection == null
                        ? mock(Connection.class) : connection,
                clock, null, sink, 600, skipTtlSeconds);
    }

    private static InfrastructureDatabaseResourceScanner scanner(
            RecordingResolver resolver, AliyunCloudInventoryGateway gateway,
            ReadOnlyCredentialVerifier verifier, Connection connection) {
        return scanner(resolver, gateway, verifier, connection, null);
    }
    private static InfrastructureDatabaseResourceScanner scanner(
            RecordingResolver resolver, AliyunCloudInventoryGateway gateway,
            ReadOnlyCredentialVerifier verifier, Connection connection,
            InfrastructurePermissionProofService proofService) {
        if (connection != null) {
            stubGenerationExpressionProbe(connection);
        }
        return new InfrastructureDatabaseResourceScanner(resolver, gateway, null,
                Collections.singleton(verifier),
                (endpoint, username, password) -> connection == null
                        ? mock(Connection.class) : connection,
                Clock.fixed(NOW, ZoneOffset.UTC), proofService);
    }

    /**
     * MySQL table metadata and deep table scans first probe whether the connected
     * server exposes {@code information_schema.columns.generation_expression}
     * (MySQL &gt;= 5.7). Mock connections must answer that single COUNT row or
     * {@code prepareStatement} returns null and the scan/tableMetadata path NPEs.
     */
    private static void stubGenerationExpressionProbe(Connection connection) {
        PreparedStatement probe = mock(PreparedStatement.class);
        ResultSet probeRows = mock(ResultSet.class);
        try {
            when(connection.prepareStatement(
                    InfrastructureDatabaseResourceScanner.MYSQL_GENERATION_EXPRESSION_PROBE_SQL))
                    .thenReturn(probe);
            when(probe.executeQuery()).thenReturn(probeRows);
            when(probeRows.next()).thenReturn(true);
            when(probeRows.getInt(1)).thenReturn(1);
        } catch (SQLException exception) {
            throw new AssertionError(exception);
        }
    }

    private static InfrastructureSource mysqlSource() {
        return source(InfrastructureProviderType.NACOS, InfrastructureProductType.MYSQL);
    }

    /**
     * 2026-11-29：Oracle / SQL Server 走同一 DB 扫描链（方言分派）。
     * 锁两件事：目录/表来自权限中立系统表；表行必须真实入库。
     */
    @org.junit.jupiter.api.Test
    void oracleScanEnumeratesTablesFromAllTables() throws Exception {
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement schema = mock(Statement.class);
        Statement tables = mock(Statement.class);
        // rows() 内部会 mock(ResultSet)，不能在 thenReturn 参数里内联调用（Mockito 禁止嵌套桩）
        ResultSet oracleSchemaRows = rows(new String[][]{{"DMETL"}});
        ResultSet oracleTableRows = rows(new String[][]{{"DMETL", "ORDERS"}, {"DMETL", "POSITIONS"}});
        when(schema.executeQuery(InfrastructureDatabaseResourceScanner.ORACLE_CURRENT_SCHEMA_SQL))
                .thenReturn(oracleSchemaRows);
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.ORACLE_TABLES_SQL))
                .thenReturn(oracleTableRows);
        when(connection.createStatement()).thenReturn(schema, tables);
        InfrastructureSource oracle = source(InfrastructureProviderType.NACOS,
                InfrastructureProductType.ORACLE);
        resolver.resolved = resolved(oracle,
                "jdbc:oracle:thin:@//db.test:1521/ORCL", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver,
                mock(AliyunCloudInventoryGateway.class), new NoopVerifier(), connection);

        InfrastructureScanBatch batch = scanner.scan(oracle,
                EnumSet.of(InfrastructureResourceType.DATABASE, InfrastructureResourceType.TABLE));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals(4, batch.getResources().size(), "INSTANCE + DATABASE + 2 TABLE");
        assertEquals("DMETL", batch.getResources().get(1).getResourceName());
        assertEquals("ORDERS", batch.getResources().get(2).getResourceName());
        assertEquals("POSITIONS", batch.getResources().get(3).getResourceName());
        verify(tables).executeQuery(InfrastructureDatabaseResourceScanner.ORACLE_TABLES_SQL);
        verify(connection).close();
    }

    @org.junit.jupiter.api.Test
    void sqlServerScanEnumeratesTablesFromSysTables() throws Exception {
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement database = mock(Statement.class);
        Statement tables = mock(Statement.class);
        ResultSet sqlServerDbRows = rows(new String[][]{{"etl_qa"}});
        ResultSet sqlServerTableRows = rows(new String[][]{{"dbo", "T_ORDER"}, {"dbo", "T_TRADE"}});
        when(database.executeQuery(InfrastructureDatabaseResourceScanner.SQLSERVER_CURRENT_DATABASE_SQL))
                .thenReturn(sqlServerDbRows);
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.SQLSERVER_TABLES_SQL))
                .thenReturn(sqlServerTableRows);
        when(connection.createStatement()).thenReturn(database, tables);
        InfrastructureSource sqlServer = source(InfrastructureProviderType.NACOS,
                InfrastructureProductType.SQLSERVER);
        resolver.resolved = resolved(sqlServer,
                "jdbc:sqlserver://db.test:1433;databaseName=etl_qa", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver,
                mock(AliyunCloudInventoryGateway.class), new NoopVerifier(), connection);

        InfrastructureScanBatch batch = scanner.scan(sqlServer,
                EnumSet.of(InfrastructureResourceType.DATABASE, InfrastructureResourceType.TABLE));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals(4, batch.getResources().size(), "INSTANCE + DATABASE + 2 TABLE");
        assertEquals("etl_qa", batch.getResources().get(1).getResourceName());
        assertEquals("T_ORDER", batch.getResources().get(2).getResourceName());
        verify(tables).executeQuery(InfrastructureDatabaseResourceScanner.SQLSERVER_TABLES_SQL);
        verify(connection).close();
    }

    /** 方言 URL 形态门禁：Oracle thin @//service、SQL Server ;databaseName=。 */
    @org.junit.jupiter.api.Test
    void dialectJdbcUrlsCarryServiceAndDatabase() throws Exception {
        InfrastructureDatabaseResourceScanner instance = scanner(new RecordingResolver(),
                mock(AliyunCloudInventoryGateway.class), new NoopVerifier(), null);
        java.lang.reflect.Method m = InfrastructureDatabaseResourceScanner.class
                .getDeclaredMethod("jdbcUrl", InfrastructureProductType.class,
                        String.class, String.class);
        m.setAccessible(true);
        assertEquals("jdbc:oracle:thin:@//10.0.0.1:1521/ORCL",
                m.invoke(instance, InfrastructureProductType.ORACLE, "10.0.0.1:1521", "ORCL"));
        assertEquals("jdbc:oracle:thin:@//10.0.0.1:1521/ORCL",
                m.invoke(instance, InfrastructureProductType.ORACLE, "10.0.0.1:1521", null),
                "缺省 service 不得留空路径");
        String sqlServer = (String) m.invoke(instance, InfrastructureProductType.SQLSERVER,
                "10.0.0.2:1433", "etl");
        assertTrue(sqlServer.startsWith("jdbc:sqlserver://10.0.0.2:1433;databaseName=etl"),
                "SQL Server URL 必须带 databaseName: " + sqlServer);
        assertTrue(sqlServer.contains("encrypt=false"), "自签证书环境需 encrypt=false");
    }

    /** 2026-11-29：Bean 构造必须接受扫描读超时（120s）——两处都走 timeoutSeconds()
     *  会抛 "verification timeout must be between 1 and 30"，宿主启动即失败（20 条上下文测试实测红）。 */
    @org.junit.jupiter.api.Test
    void beanConstructionAcceptsLongScanReadTimeout() throws Exception {
        InfrastructureModuleProperties props = new InfrastructureModuleProperties();
        props.getVerification().setConnectTimeoutSeconds(3);
        props.getVerification().setOperationTimeoutSeconds(5);
        props.getResourceCatalog().setScanOperationTimeoutSeconds(120);
        // 直接打被抛异常的构造器：连接超时 3s + 读超时 120s 必须能构造成功
        java.lang.reflect.Constructor<?> ctor =
                Class.forName("io.github.dengmeiluan.infra.scanner."
                                + "InfrastructureDatabaseResourceScanner$DriverManagerConnectionFactory")
                        .getDeclaredConstructor(int.class, int.class);
        ctor.setAccessible(true);
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(
                () -> ctor.newInstance(3, 120),
                "读超时 120s 必须被接受（连接超时仍 ≤30s）；否则宿主启动失败");
    }

    /** 2026-11-29：扫描读超时必须大于验证超时——生产 POLARDB 40,206 表单查询 >5s，
     *  沿用验证的 5s 会让大库每轮 sqlState=08S01 断连降级。 */
    @org.junit.jupiter.api.Test
    void scanReadTimeoutExceedsVerificationTimeoutForBigCatalogs() throws Exception {
        InfrastructureModuleProperties props = new InfrastructureModuleProperties();
        props.getVerification().setOperationTimeoutSeconds(5);
        props.getResourceCatalog().setScanOperationTimeoutSeconds(120);
        java.lang.reflect.Method m = InfrastructureDatabaseResourceScanner.class
                .getDeclaredMethod("scanOperationTimeoutSeconds", InfrastructureModuleProperties.class);
        m.setAccessible(true);
        int scan = (int) m.invoke(null, props);
        assertTrue(scan >= 120, "扫描读超时默认必须容得下大库 catalog 查询，实际 " + scan);
        assertTrue(scan > props.getVerification().getOperationTimeoutSeconds(),
                "扫描读超时必须严格大于验证超时（验证要快、扫描要容得下大库）");

        props.getResourceCatalog().setScanOperationTimeoutSeconds(9999);
        int capped = (int) m.invoke(null, props);
        assertEquals(600, capped, "上限 600s，防单查询永久挂住扫描线程");
        props.getResourceCatalog().setScanOperationTimeoutSeconds(0);
        assertEquals(120, (int) m.invoke(null, props), "非法值退回默认 120");
    }

    /** 2026-11-29：Oracle 的库/服务名在 serviceName 字段（解析器口径），不能只看 database。
     *  负控历史：只读 database → 恒用 ORCL，真实 PDB 连不上。 */
    @org.junit.jupiter.api.Test
    void oracleServiceNameBeatsDatabaseFieldDefault() {
        java.util.Map<String, String> fields = new java.util.HashMap<>();
        fields.put("serviceName", "DMETLPDB");
        fields.put("database", "ignored");
        assertEquals("DMETLPDB",
                InfrastructureDatabaseResourceScanner.databaseOf(
                        InfrastructureProductType.ORACLE, fields));
        fields.clear();
        fields.put("database", "fallbackdb");
        assertEquals("fallbackdb",
                InfrastructureDatabaseResourceScanner.databaseOf(
                        InfrastructureProductType.ORACLE, fields),
                "无 serviceName 时回退 database，不能直接给 ORCL");
        assertEquals("etl_qa",
                InfrastructureDatabaseResourceScanner.databaseOf(
                        InfrastructureProductType.SQLSERVER,
                        java.util.Collections.singletonMap("database", "etl_qa")),
                "SQL Server 仍取 database");
    }

    /** 2026-11-29：四种方言 URL 都必须能拿到带超时键的 Properties——漏一种即扫描期
     *  抛 Unsupported database JDBC endpoint（Oracle 实测驱动层假红）。 */
    @org.junit.jupiter.api.Test
    void dialectJdbcUrlsAllYieldDriverPropertiesWithTimeouts() throws Exception {
        InfrastructureDatabaseResourceScanner instance = scanner(new RecordingResolver(),
                mock(AliyunCloudInventoryGateway.class), new NoopVerifier(), null);
        java.lang.reflect.Method m = InfrastructureDatabaseResourceScanner.class
                .getDeclaredMethod("driverProperties", String.class, String.class,
                        String.class, int.class, int.class);
        m.setAccessible(true);
        String[][] cases = {
                {"jdbc:mysql://db:3306/app", "connectTimeout"},
                {"jdbc:postgresql://db:5432/app", "connectTimeout"},
                {"jdbc:oracle:thin:@//db:1521/ORCL", "oracle.net.CONNECT_TIMEOUT"},
                {"jdbc:sqlserver://db:1433;databaseName=etl;encrypt=false", "loginTimeout"},
        };
        for (String[] c : cases) {
            java.util.Properties p = (java.util.Properties) m.invoke(
                    instance, c[0], "u", "p", 5, 8);
            assertNotNull(p.getProperty(c[1]),
                    c[0] + " 必须带 " + c[1] + " 超时键，否则扫描期抛 Unsupported endpoint");
        }
    }

    private static InfrastructureSource postgresSource() {
        return source(InfrastructureProviderType.NACOS, InfrastructureProductType.POSTGRESQL);
    }

    private static InfrastructureSource cloud(InfrastructureProductType product) {
        InfrastructureSource source = InfrastructureSource.builder().sourceKey(null)
                .providerType(InfrastructureProviderType.ALIYUN).environment("prod")
                .regionId("cn-test").productType(product).registrationAlias("cloud")
                .instanceId("Rds-CaseSensitive").instanceName("database")
                .safeAttributes(Collections.singletonMap("engine", "MYSQL")).build();
        return withSourceKey(source);
    }

    private static InfrastructureSource source(InfrastructureProviderType provider,
                                                InfrastructureProductType product) {
        return source(provider, product, "dev");
    }

    private static InfrastructureSource source(InfrastructureProviderType provider,
                                                InfrastructureProductType product,
                                                String environment) {
        InfrastructureSource source = InfrastructureSource.builder().sourceKey(null)
                .providerType(provider).environment(environment).regionId("cn-test")
                .productType(product).registrationAlias("registration")
                .instanceId("nacos-db").instanceName("database")
                .clusterAlias(provider == InfrastructureProviderType.SELF_HOSTED ? "cluster" : null)
                .namespaceId("public").namespaceName("public").group("DEFAULT_GROUP")
                .dataId("db.yml").connectionLocator(new SourceLocator(
                        "connection", "source", "cn-test", "nacos-db", "database",
                "public", "public", "DEFAULT_GROUP", "db.yml", "YAML", "DATABASE", product.name()))
                .safeAttributes(Collections.emptyMap()).build();
        return withSourceKey(source);
    }

    private static InfrastructureSource withSourceKey(InfrastructureSource source) {
        String sourceKey = new io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory()
                .sourceKey(source);
        return InfrastructureSource.builder().sourceKey(sourceKey)
                .providerType(source.getProviderType()).environment(source.getEnvironment())
                .regionId(source.getRegionId()).productType(source.getProductType())
                .registrationAlias(source.getRegistrationAlias()).instanceId(source.getInstanceId())
                .instanceName(source.getInstanceName()).clusterAlias(source.getClusterAlias())
                .namespaceId(source.getNamespaceId()).namespaceName(source.getNamespaceName())
                .group(source.getGroup()).dataId(source.getDataId())
                .connectionLocator(source.getConnectionLocator()).safeAttributes(source.getSafeAttributes())
                .build();
    }

    private static ResolvedInfrastructureConnection resolved(
            InfrastructureSource source, String endpoint, String username, String password) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("url", endpoint);
        fields.put("username", username);
        Map<String, String> secrets = password == null
                ? Collections.emptyMap() : Collections.singletonMap("password", password);
        return new ResolvedInfrastructureConnection(source.getConnectionLocator(), "db", endpoint,
                username, password == null ? SecretState.MISSING : SecretState.AVAILABLE,
                "SUCCESS", null, fields, secrets, Collections.emptyMap());
    }

    @Test
    void tablePanelsReturnOverviewAndIndexes() throws Exception {
        // 第二十五轮：TABLE 实时面（行数/引擎/体量 KV + 索引子表）
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver,
                mock(AliyunCloudInventoryGateway.class), new NoopVerifier(), connection);

        PreparedStatement tableStmt = mock(PreparedStatement.class);
        ResultSet tableRs = mock(ResultSet.class);
        when(connection.prepareStatement(org.mockito.ArgumentMatchers
                .contains("TABLE_NAME = ?"))).thenReturn(tableStmt);
        when(tableStmt.executeQuery()).thenReturn(tableRs);
        when(tableRs.next()).thenReturn(true);
        when(tableRs.getString(1)).thenReturn("1061746");
        when(tableRs.getLong(2)).thenReturn(1536L);
        when(tableRs.getLong(3)).thenReturn(512L);
        when(tableRs.getString(4)).thenReturn("InnoDB");
        when(tableRs.getString(5)).thenReturn("utf8mb4_general_ci");
        when(tableRs.getString(6)).thenReturn("2026-08-01 10:00:00");
        when(tableRs.getString(7)).thenReturn(null);
        when(tableRs.getString(8)).thenReturn("订单表");

        PreparedStatement indexStmt = mock(PreparedStatement.class);
        ResultSet indexRs = mock(ResultSet.class);
        when(connection.prepareStatement(org.mockito.ArgumentMatchers
                .contains("information_schema.statistics"))).thenReturn(indexStmt);
        when(indexStmt.executeQuery()).thenReturn(indexRs);
        when(indexRs.next()).thenReturn(true, true, false);
        when(indexRs.getString(1)).thenReturn("PRIMARY", "idx_status");
        when(indexRs.getString(2)).thenReturn("0", "1");
        when(indexRs.getString(4)).thenReturn("id", "status");
        when(indexRs.getString(5)).thenReturn(null, "12");

        InfrastructureResourcePanelVO panels = scanner.tableDetailPanels(
                mysqlSource(), tableTarget(InfrastructureProductType.MYSQL));

        assertEquals("DATABASE_TABLE", panels.getPanelKind());
        assertEquals(2, panels.getSections().size());
        Map<String, String> kv = new LinkedHashMap<>();
        panels.getSections().get(0).getEntries().forEach(
                entry -> kv.put(entry.getLabel(), entry.getValue()));
        assertEquals("orders_00", kv.get("表"));
        assertEquals("app", kv.get("所在库"));
        assertEquals("1,061,746", kv.get("行数"));
        assertEquals("1.5 KiB", kv.get("数据大小"));
        assertEquals("512 B", kv.get("索引大小"));
        assertEquals("2.0 KiB", kv.get("总大小"));
        assertEquals("InnoDB", kv.get("引擎"));
        assertEquals("utf8mb4_general_ci", kv.get("排序规则"));
        assertEquals("订单表", kv.get("表注释"));
        InfrastructureResourcePanelVO.Section indexes = panels.getSections().get(1);
        assertEquals(java.util.Arrays.asList("PRIMARY", "主键", "id"), indexes.getRows().get(0));
        assertEquals(java.util.Arrays.asList("idx_status", "普通索引", "status(12)"),
                indexes.getRows().get(1));
    }

    @Test
    void tablePanelsMissingRowFailsNotFound() throws Exception {
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        resolver.resolved = resolved(mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver,
                mock(AliyunCloudInventoryGateway.class), new NoopVerifier(), connection);
        PreparedStatement tableStmt = mock(PreparedStatement.class);
        ResultSet tableRs = mock(ResultSet.class);
        when(connection.prepareStatement(org.mockito.ArgumentMatchers
                .contains("TABLE_NAME = ?"))).thenReturn(tableStmt);
        when(tableStmt.executeQuery()).thenReturn(tableRs);
        when(tableRs.next()).thenReturn(false);
        assertThrows(BizException.class, () -> scanner.tableDetailPanels(
                mysqlSource(), tableTarget(InfrastructureProductType.MYSQL)));
    }

    @Test
    void tablePanelsRejectNonTableTarget() {
        RecordingResolver resolver = new RecordingResolver();
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver,
                mock(AliyunCloudInventoryGateway.class), new NoopVerifier(), null);
        assertThrows(BizException.class, () -> scanner.tableDetailPanels(
                mysqlSource(), databaseTarget(InfrastructureProductType.MYSQL)));
        assertEquals(0, resolver.resolveCalls);
    }

    private static InfrastructureVerificationTarget tableTarget(
            InfrastructureProductType productType) {
        return InfrastructureVerificationTarget.builder()
                .resourceKey(String.join("", Collections.nCopies(64, "a")))
                .productType(productType)
                .resourceType(InfrastructureResourceType.TABLE)
                .resourceName("orders_00")
                .parentPath("app")
                .build();
    }

    private static InfrastructureSource productionSource() {
        return source(InfrastructureProviderType.NACOS,
                InfrastructureProductType.MYSQL, "prod");
    }

    /**
     * A production-shaped resolved connection that already passes the read-only
     * credential half of the observation gate, so tests can isolate the proof half.
     */
    private static ResolvedInfrastructureConnection readOnlyResolved(
            InfrastructureSource source) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("roHost", "readonly.test:3306");
        fields.put("roUser", "reader");
        fields.put("credentialMode", "READ_ONLY_PREFIX");
        return new ResolvedInfrastructureConnection(source.getConnectionLocator(), "db",
                "masked", "masked", SecretState.AVAILABLE, "SUCCESS", null, fields,
                Collections.singletonMap("ro_passwd", "secret"), Collections.emptyMap());
    }

    private static InfrastructureTableMetadataVO productionTableMetadata(
            Connection connection, InfrastructurePermissionProofService proofService) {
        InfrastructureSource source = productionSource();
        RecordingResolver resolver = new RecordingResolver();
        resolver.resolved = readOnlyResolved(source);
        InfrastructureDatabaseResourceScanner scanner = scanner(resolver,
                mock(AliyunCloudInventoryGateway.class), new NoopVerifier(),
                connection, proofService);
        return scanner.tableMetadata(
                source, tableTarget(InfrastructureProductType.MYSQL));
    }

    private static void stubMysqlTableMetadata(Connection connection) throws Exception {
        PreparedStatement columns = mock(PreparedStatement.class);
        PreparedStatement viewColumns = mock(PreparedStatement.class);
        PreparedStatement indexes = mock(PreparedStatement.class);
        PreparedStatement comment = mock(PreparedStatement.class);
        ResultSet columnRows = rows(new String[][]{
                {"1", "id", "bigint", null, "19", "0", "NO", "auto_increment", "", null, "NULL"},
                {"2", "tenant_id", "varchar", "32", null, null, "NO", "", "", null, "NULL"}
        });
        ResultSet indexRows = rows(new String[][]{
                {"PRIMARY", "0", "1", "id", null}
        });
        ResultSet commentRows = rows(new String[][]{});
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.MYSQL_TABLE_COLUMNS_SQL))
                .thenReturn(columns);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.MYSQL_TABLE_INDEXES_SQL))
                .thenReturn(indexes);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.MYSQL_TABLE_COMMENT_SQL))
                .thenReturn(comment);
        when(columns.executeQuery()).thenReturn(columnRows);
        when(indexes.executeQuery()).thenReturn(indexRows);
        when(comment.executeQuery()).thenReturn(commentRows);
    }

    private static InfrastructureTableMetadataVO mysqlTableMetadata(
            Connection connection) throws Exception {
        PreparedStatement columns = mock(PreparedStatement.class);
        PreparedStatement viewColumns = mock(PreparedStatement.class);
        PreparedStatement indexes = mock(PreparedStatement.class);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.MYSQL_TABLE_COLUMNS_SQL))
                .thenReturn(columns);
        when(connection.prepareStatement(
                InfrastructureDatabaseResourceScanner.MYSQL_TABLE_INDEXES_SQL))
                .thenReturn(indexes);
        ResultSet columnRows = rows(new String[][]{
                {"1", "id", "bigint", null, "19", "0", "NO", "auto_increment", "", null, "NULL"},
                {"2", "tenant_id", "varchar", "32", null, null, "NO", "", "", null, "NULL"},
                {"3", "created_at", "timestamp", null, null, null, "YES", "", "", null, "NULL"}
        });
        ResultSet indexRows = rows(new String[][]{
                {"PRIMARY", "0", "1", "id", null}
        });
        when(columns.executeQuery()).thenReturn(columnRows);
        when(indexes.executeQuery()).thenReturn(indexRows);
        RecordingResolver resolver = new RecordingResolver();
        resolver.resolved = resolved(
                mysqlSource(), "jdbc:mysql://db.test/app", "reader", "secret");
        InfrastructureDatabaseResourceScanner scanner = scanner(
                resolver, mock(AliyunCloudInventoryGateway.class),
                new NoopVerifier(), connection);
        return scanner.tableMetadata(
                mysqlSource(), tableTarget(InfrastructureProductType.MYSQL));
    }

    private static ResultSet rows(String[][] values) throws Exception {
        ResultSet result = mock(ResultSet.class);
        final int[] index = {-1};
        when(result.next()).thenAnswer(invocation -> ++index[0] < values.length);
        when(result.getString(org.mockito.ArgumentMatchers.anyInt())).thenAnswer(
                invocation -> values[index[0]][invocation.getArgument(0, Integer.class) - 1]);
        return result;
    }

    private static ScannedInfrastructureResource resource(
            InfrastructureScanBatch batch, String resourceName) {
        return batch.getResources().stream()
                .filter(value -> resourceName.equals(value.getResourceName()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "Missing scanned resource: " + resourceName));
    }

    private static final class RecordingResolver implements InfrastructureConnectionResolver {
        private ResolvedInfrastructureConnection resolved;
        private int resolveCalls;

        @Override
        public java.util.List<SourceLocator> discoverSources(
                io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery query) {
            throw new AssertionError("scanner must not discover sources");
        }

        @Override
        public <T> T withResolvedConnection(SourceLocator source,
                                            java.util.function.Function<ResolvedInfrastructureConnection, T> callback) {
            resolveCalls++;
            return callback.apply(resolved);
        }
    }

    private static class NoopVerifier implements ReadOnlyCredentialVerifier {
        @Override
        public boolean supports(InfrastructureProductType productType) {
            return productType == InfrastructureProductType.MYSQL
                    || productType == InfrastructureProductType.POLARDB_MYSQL
                    || productType == InfrastructureProductType.POSTGRESQL
                    || productType == InfrastructureProductType.POLARDB_POSTGRESQL;
        }

        @Override
        public void verify(Connection connection) throws java.sql.SQLException {
            connection.setReadOnly(true);
        }
    }

    @Test
    void postgresReadOnlyConnectionUsesConfiguredDatabaseInsteadOfPostgresFallback() throws Exception {
        // 产线实锤（2026-08-14）：polarpg_general_conn.database=qa 从未被消费，
        // jdbcUrl 硬兜底 /postgres → 扫描连维护库，qa 业务库 3131 张表全漏收。
        // READ_ONLY_PREFIX + database=qa → JDBC URL 必须走 /qa。
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(connection.createStatement()).thenReturn(statement);
        ResultSet currentDbQa = rows(new String[][]{{"qa"}});
        when(statement.executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_CURRENT_DATABASE_SQL))
                .thenReturn(currentDbQa);
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("roHost", "pg.test:5432");
        fields.put("roUser", "reader");
        fields.put("credentialMode", "READ_ONLY_PREFIX");
        fields.put("database", "qa");
        resolver.resolved = new ResolvedInfrastructureConnection(
                postgresSource().getConnectionLocator(),
                "db", "masked", "masked", SecretState.AVAILABLE, "SUCCESS", null, fields,
                Collections.singletonMap("ro_passwd", "secret"), Collections.emptyMap());
        CapturingFactory factory = new CapturingFactory(connection);
        InfrastructureDatabaseResourceScanner scanner = new InfrastructureDatabaseResourceScanner(resolver,
                mock(AliyunCloudInventoryGateway.class), Collections.singleton(new NoopVerifier()),
                factory, Clock.fixed(NOW, ZoneOffset.UTC));

        scanner.scan(postgresSource(), Collections.singleton(InfrastructureResourceType.DATABASE));

        assertEquals("jdbc:postgresql://pg.test:5432/qa", factory.endpoint);
    }

    @Test
    void postgresReadOnlyConnectionWithoutDatabaseKeepsPostgresFallback() throws Exception {
        // 无 database 键 → 维持 postgres 维护库兜底（历史行为不变：username 同名库不存在时可用）
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(connection.createStatement()).thenReturn(statement);
        ResultSet currentDb = rows(new String[][]{{"postgres"}});
        when(statement.executeQuery(InfrastructureDatabaseResourceScanner.POSTGRES_CURRENT_DATABASE_SQL))
                .thenReturn(currentDb);
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("roHost", "pg.test:5432");
        fields.put("roUser", "reader");
        fields.put("credentialMode", "READ_ONLY_PREFIX");
        resolver.resolved = new ResolvedInfrastructureConnection(
                postgresSource().getConnectionLocator(),
                "db", "masked", "masked", SecretState.AVAILABLE, "SUCCESS", null, fields,
                Collections.singletonMap("ro_passwd", "secret"), Collections.emptyMap());
        CapturingFactory factory = new CapturingFactory(connection);
        InfrastructureDatabaseResourceScanner scanner = new InfrastructureDatabaseResourceScanner(resolver,
                mock(AliyunCloudInventoryGateway.class), Collections.singleton(new NoopVerifier()),
                factory, Clock.fixed(NOW, ZoneOffset.UTC));

        scanner.scan(postgresSource(), Collections.singleton(InfrastructureResourceType.DATABASE));

        assertEquals("jdbc:postgresql://pg.test:5432/postgres", factory.endpoint);
    }

    @Test
    void readOnlyPrefixWithoutRoHostFallsBackToHostEndpointWithReadOnlyAccount() {
        // 20260921 校准（prd mysql_inter_conn 9 条实锤）：ro_user + ro_passwd 齐全
        // 但无 ro_host 的混合形态——解析器读写分支落的是 host 键（同实例双账号），
        // 探针应回退用 host 端点 + roUser + ro_passwd，而不是抛凭据缺失
        // （此前被译成「可连接但权限受限」，叙事与事实不符且证明永不可刷新）。
        RecordingResolver resolver = new RecordingResolver();
        Connection connection = mock(Connection.class);
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("host", "db.test:3306");
        fields.put("rwUser", "writer");
        fields.put("roUser", "reader");
        fields.put("credentialMode", "READ_ONLY_PREFIX");
        resolver.resolved = new ResolvedInfrastructureConnection(
                mysqlSource().getConnectionLocator(),
                "db", "masked", "masked", SecretState.AVAILABLE, "SUCCESS", null, fields,
                Collections.singletonMap("ro_passwd", "secret"), Collections.emptyMap());
        CapturingFactory factory = new CapturingFactory(connection);
        InfrastructureDatabaseResourceScanner scanner = new InfrastructureDatabaseResourceScanner(resolver,
                mock(AliyunCloudInventoryGateway.class), Collections.singleton(new NoopVerifier()),
                factory, Clock.fixed(NOW, ZoneOffset.UTC));
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey(null).productType(InfrastructureProductType.MYSQL)
                .resourceType(InfrastructureResourceType.INSTANCE).resourceName("nacos-db").build();

        InfrastructureVerificationResult result = scanner.verify(mysqlSource(), target,
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
        assertEquals("jdbc:mysql://db.test:3306", factory.endpoint);
        assertEquals("reader", factory.username);
        assertEquals("secret", factory.password);
    }

    @Test
    void readOnlyPrefixWithoutRoHostAndHostKeepsCredentialMissing() {
        // 防御：roHost 与 host 皆缺 → 维持凭据缺失（正常解析器不会产这种形态）
        RecordingResolver resolver = new RecordingResolver();
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("roUser", "reader");
        fields.put("credentialMode", "READ_ONLY_PREFIX");
        resolver.resolved = new ResolvedInfrastructureConnection(
                mysqlSource().getConnectionLocator(),
                "db", "masked", "masked", SecretState.AVAILABLE, "SUCCESS", null, fields,
                Collections.singletonMap("ro_passwd", "secret"), Collections.emptyMap());
        CapturingFactory factory = new CapturingFactory(mock(Connection.class));
        InfrastructureDatabaseResourceScanner scanner = new InfrastructureDatabaseResourceScanner(resolver,
                mock(AliyunCloudInventoryGateway.class), Collections.singleton(new NoopVerifier()),
                factory, Clock.fixed(NOW, ZoneOffset.UTC));
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey(null).productType(InfrastructureProductType.MYSQL)
                .resourceType(InfrastructureResourceType.INSTANCE).resourceName("nacos-db").build();

        InfrastructureVerificationResult result = scanner.verify(mysqlSource(), target,
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.PARTIAL, result.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED,
                result.getErrorCode());
        assertNull(factory.endpoint);
    }

    private static final class ThrowingVerifier extends NoopVerifier {
        private int invocations;

        @Override
        public void verify(Connection connection) {
            invocations++;
            throw new BizException("synthetic grant failure");
        }
    }

    private static final class CapturingFactory implements InfrastructureDatabaseResourceScanner.ConnectionFactory {
        private final Connection connection;
        private String endpoint;
        private String username;
        private String password;

        private CapturingFactory(Connection connection) {
            this.connection = connection;
        }

        @Override
        public Connection open(String endpoint, String username, String password) {
            this.endpoint = endpoint;
            this.username = username;
            this.password = password;
            return connection;
        }
    }
}

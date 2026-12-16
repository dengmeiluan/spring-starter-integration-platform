package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanBatch;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.security.InfrastructurePermissionProofService;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.security.ReadOnlyCredentialVerifier;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.OngoingStubbing;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 2026-11-29 2.0.370：Oracle / SQL Server 方言实时面板与 SCHEMA 产出。
 *
 * <p>产线验收证据（2.0.369）：ORACLE/SQLSERVER 的资源中心抽屉返回
 * {@code panelKind=null / sections=0}——4 条 INSTANCE 资源点开全空。根因两层：
 * 面板 provider 的 SQL_PRODUCTS 未含这两种产品（注册表 fail-closed），
 * scanner 也只实现 MySQL/PG 两条面板分支；同时 resourceTypes 声明了 SCHEMA
 * 但 listMetadata 从不产 SCHEMA（声明≠产出）。本套件锁住修复后的四条契约：</p>
 *
 * <ol>
 *   <li>两方言的 INSTANCE 面板必须回显版本/会话等真实列（不再是空抽屉）；</li>
 *   <li>v$/sys.dm_* 无授权时条目降级为「— + 所需权限」，整套面板不 500；</li>
 *   <li>DATABASE/SCHEMA/TABLE 面板按方言 SQL 取数（all_tables / sys.*）；</li>
 *   <li>扫描真实产出 SCHEMA 行（与 resourceTypes 声明一致）。</li>
 * </ol>
 */
class DatabaseDialectPanelTests {

    // ──── 固定解析器 / 建源 ────

    private static final class FixedResolver implements InfrastructureConnectionResolver {
        private ResolvedInfrastructureConnection resolved;

        @Override
        public List<SourceLocator> discoverSources(
                io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery query) {
            return Collections.emptyList();
        }

        @Override
        public <T> T withResolvedConnection(
                SourceLocator source, Function<ResolvedInfrastructureConnection, T> callback) {
            return callback.apply(resolved);
        }
    }

    private static final class NoopVerifier implements ReadOnlyCredentialVerifier {
        @Override
        public boolean supports(InfrastructureProductType productType) {
            return productType == InfrastructureProductType.ORACLE
                    || productType == InfrastructureProductType.SQLSERVER;
        }

        @Override
        public void verify(Connection connection) throws SQLException {
            connection.setReadOnly(true);
        }
    }

    private static SourceLocator locator(InfrastructureProductType product) {
        return new SourceLocator(
                "connection-" + product.name().toLowerCase(), "qa-config-nacos",
                "cn-shanghai", "mse-test", "mse-test", "public", "public", "qa",
                product.name().toLowerCase() + "_conn.properties", "PROPERTIES",
                "DATABASE", product.name());
    }

    private static InfrastructureSource source(InfrastructureProductType product) {
        InfrastructureSource draft = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment("qa")
                .regionId("cn-shanghai")
                .productType(product)
                .registrationAlias("qa2-config-nacos")
                .instanceId("mse-test")
                .instanceName("mse-test")
                .namespaceId("public")
                .namespaceName("public")
                .group("qa")
                .dataId(product.name().toLowerCase() + "_conn.properties")
                .connectionLocator(locator(product))
                .safeAttributes(Collections.emptyMap())
                .build();
        // validateSourceIdentity 需要真实 sourceKey（与生产同源的 keyFactory 计算）。
        String sourceKey = new io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory()
                .sourceKey(draft);
        return InfrastructureSource.builder()
                .sourceKey(sourceKey)
                .providerType(draft.getProviderType())
                .environment(draft.getEnvironment())
                .regionId(draft.getRegionId())
                .productType(draft.getProductType())
                .registrationAlias(draft.getRegistrationAlias())
                .instanceId(draft.getInstanceId())
                .instanceName(draft.getInstanceName())
                .namespaceId(draft.getNamespaceId())
                .namespaceName(draft.getNamespaceName())
                .group(draft.getGroup())
                .dataId(draft.getDataId())
                .connectionLocator(draft.getConnectionLocator())
                .safeAttributes(draft.getSafeAttributes())
                .build();
    }

    private static ResolvedInfrastructureConnection resolved(
            InfrastructureSource source, String endpoint) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("url", endpoint);
        fields.put("username", "reader");
        Map<String, String> secrets = Collections.singletonMap("password", "secret");
        return new ResolvedInfrastructureConnection(
                source.getConnectionLocator(), "db", endpoint, "reader",
                SecretState.AVAILABLE, "SUCCESS", null, fields, secrets,
                Collections.emptyMap());
    }

    private static InfrastructureDatabaseResourceScanner scanner(
            FixedResolver resolver, Connection connection) {
        return new InfrastructureDatabaseResourceScanner(
                resolver, null, null,
                Collections.<ReadOnlyCredentialVerifier>singletonList(new NoopVerifier()),
                (endpoint, username, password) -> connection,
                Clock.fixed(Instant.parse("2026-11-29T09:00:00Z"), ZoneOffset.UTC),
                (InfrastructurePermissionProofService) null, null, 600);
    }

    private static InfrastructureDatabaseResourceScanner scannerFor(FixedResolver resolver,
                                                                   Connection connection,
                                                                   InfrastructureProductType product) {
        resolver.resolved = resolved(source(product),
                product == InfrastructureProductType.ORACLE
                        ? "jdbc:oracle:thin:@//db.test:1521/ORCL"
                        : "jdbc:sqlserver://db.test:1433;databaseName=etl_qa");
        return scanner(resolver, connection);
    }

    private static InfrastructureVerificationTarget target(
            InfrastructureProductType product, InfrastructureResourceType type, String name) {
        return InfrastructureVerificationTarget.builder()
                .resourceKey(String.join("", Collections.nCopies(64, "a")))
                .productType(product)
                .resourceType(type)
                .resourceName(name)
                .parentPath(type == InfrastructureResourceType.TABLE ? "DMETL" : null)
                .build();
    }

    // ──── JDBC 桩 ────

    /** 键值面板查询统一走 prepareStatement + ResultSet 元数据（列数）。 */
    private static ResultSet panelResult(String[][] rows) throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        ResultSetMetaData meta = mock(ResultSetMetaData.class);
        when(rs.getMetaData()).thenReturn(meta);
        when(meta.getColumnCount()).thenReturn(rows.length == 0 ? 1 : rows[0].length);
        OngoingStubbing<Boolean> next = when(rs.next());
        for (int i = 0; i < rows.length; i++) {
            next = next.thenReturn(true);
        }
        next.thenReturn(false);
        if (rows.length > 0) {
            for (int c = 0; c < rows[0].length; c++) {
                OngoingStubbing<String> value = when(rs.getString(c + 1));
                for (String[] row : rows) {
                    value = value.thenReturn(row[c]);
                }
            }
        }
        return rs;
    }

    private static void stub(Connection connection, String sqlFragment, ResultSet result)
            throws SQLException {
        PreparedStatement statement = mock(PreparedStatement.class);
        when(connection.prepareStatement(contains(sqlFragment))).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(result);
    }

    private static Map<String, String> entriesOf(InfrastructureResourcePanelVO.Section section) {
        Map<String, String> entries = new LinkedHashMap<>();
        for (InfrastructureResourcePanelVO.Entry entry : section.getEntries()) {
            entries.put(entry.getLabel(), entry.getValue());
        }
        return entries;
    }

    // ──── INSTANCE ────

    @Test
    void oracleInstancePanelsRenderVersionAndSessions() throws Exception {
        Connection connection = mock(Connection.class);
        stub(connection, "product_component_version", panelResult(
                new String[][]{{"19.0.0.0.0"}}));
        stub(connection, "SYS_CONTEXT('USERENV','DB_NAME')", panelResult(
                new String[][]{{"ORCL", "ORCL1", "db-host"}}));
        stub(connection, "v$instance", panelResult(
                new String[][]{{"OPEN", "2026-11-01 10:00:00"}}));
        stub(connection, "v$session", panelResult(new String[][]{{"42"}}));

        InfrastructureResourcePanelVO panels = scannerFor(new FixedResolver(), connection,
                InfrastructureProductType.ORACLE)
                .instanceDetailPanels(source(InfrastructureProductType.ORACLE),
                        target(InfrastructureProductType.ORACLE,
                                InfrastructureResourceType.INSTANCE, "mse-5ac47200"));

        assertEquals("DATABASE_INSTANCE_ORA", panels.getPanelKind());
        assertEquals(1, panels.getSections().size());
        Map<String, String> kv = entriesOf(panels.getSections().get(0));
        assertEquals("19.0.0.0.0", kv.get("数据库版本"));
        assertEquals("ORCL", kv.get("数据库"));
        assertEquals("OPEN", kv.get("运行状态"));
        assertEquals("42", kv.get("当前会话数"));
    }

    @Test
    void oracleInstancePanelsDegradeWhenVViewsDenied() throws Exception {
        Connection connection = mock(Connection.class);
        stub(connection, "product_component_version", panelResult(
                new String[][]{{"19.0.0.0.0"}}));
        when(connection.prepareStatement(contains("v$instance")))
                .thenThrow(new SQLException("ORA-00942: table or view does not exist"));
        when(connection.prepareStatement(contains("v$session")))
                .thenThrow(new SQLException("ORA-00942: table or view does not exist"));

        InfrastructureResourcePanelVO panels = scannerFor(new FixedResolver(), connection,
                InfrastructureProductType.ORACLE)
                .instanceDetailPanels(source(InfrastructureProductType.ORACLE),
                        target(InfrastructureProductType.ORACLE,
                                InfrastructureResourceType.INSTANCE, "mse-5ac47200"));

        Map<String, String> kv = entriesOf(panels.getSections().get(0));
        assertEquals("—", kv.get("运行状态"), "无授权时如实给「—」而不是整块 500 或空面板");
        assertEquals("19.0.0.0.0", kv.get("数据库版本"), "其余可读条目照常展示");
        assertTrue(panels.getSections().get(0).getEntries().stream().anyMatch(entry ->
                        entry.getLabel().equals("运行状态") && entry.getHint() != null
                                && entry.getHint().contains("v$instance")),
                "降级行必须说明所需权限（空要有证据）");
    }

    @Test
    void sqlServerInstancePanelsRenderServerProperties() throws Exception {
        Connection connection = mock(Connection.class);
        stub(connection, "SERVERPROPERTY('ServerName')", panelResult(
                new String[][]{{"db-host", "15.0.4405.4", "Standard Edition"}}));
        stub(connection, "sys.dm_exec_sessions", panelResult(new String[][]{{"37"}}));
        stub(connection, "FROM sys.databases", panelResult(new String[][]{{"12"}}));
        stub(connection, "dm_os_sys_info", panelResult(new String[][]{{"864000"}}));

        InfrastructureResourcePanelVO panels = scannerFor(new FixedResolver(), connection,
                InfrastructureProductType.SQLSERVER)
                .instanceDetailPanels(source(InfrastructureProductType.SQLSERVER),
                        target(InfrastructureProductType.SQLSERVER,
                                InfrastructureResourceType.INSTANCE, "mse-95a386b0"));

        assertEquals("DATABASE_INSTANCE_MSSQL", panels.getPanelKind());
        Map<String, String> kv = entriesOf(panels.getSections().get(0));
        assertEquals("db-host", kv.get("服务器名"));
        assertEquals("15.0.4405.4", kv.get("数据库版本"));
        assertEquals("37", kv.get("当前会话数"));
        assertEquals("12", kv.get("数据库数"));
        assertEquals("10 天", kv.get("运行天数"));
    }

    @Test
    void panelConnectionFailureSurfacesAsSourceUnreachable() {
        // 产线 2.0.370 实测：ORACLE 面板曾返回 503「Read-only credential verification
        // failed」——连接建立期 08xxx 被泛化成凭据失败。面板须与扫描同口径译
        // SOURCE_UNREACHABLE，运维才会去查网络而不是换口令。
        FixedResolver resolver = new FixedResolver();
        InfrastructureSource oracle = source(InfrastructureProductType.ORACLE);
        resolver.resolved = resolved(oracle, "jdbc:oracle:thin:@//db.test:1521/ORCL");
        InfrastructureDatabaseResourceScanner unreachable = new InfrastructureDatabaseResourceScanner(
                resolver, null, null,
                Collections.<ReadOnlyCredentialVerifier>singletonList(new NoopVerifier()),
                (endpoint, username, password) -> {
                    throw new SQLException("IO Error: The Network Adapter could not establish "
                            + "the connection", "08006");
                },
                Clock.fixed(Instant.parse("2026-11-29T09:00:00Z"), ZoneOffset.UTC),
                (InfrastructurePermissionProofService) null, null, 600);

        io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException failure =
                org.junit.jupiter.api.Assertions.assertThrows(
                        io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException.class,
                        () -> unreachable.instanceDetailPanels(oracle,
                                target(InfrastructureProductType.ORACLE,
                                        InfrastructureResourceType.INSTANCE, "mse-5ac47200")));
        assertEquals(io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode
                        .SOURCE_UNREACHABLE, failure.getErrorCode());
    }

    // ──── DATABASE / SCHEMA / TABLE ────

    @Test
    void oracleDatabasePanelsSummariseAllTablesAndTopTables() throws Exception {
        Connection connection = mock(Connection.class);
        stub(connection, "SYS_CONTEXT('USERENV','SERVICE_NAME')", panelResult(
                new String[][]{{"ORCLPDB", "ORCL"}}));
        stub(connection, "COUNT(DISTINCT owner)", panelResult(
                new String[][]{{"120", "7", "450000", "9000"}}));
        stub(connection, "ORDER BY blocks DESC", panelResult(new String[][]{
                {"DMETL", "ORDERS", "12000", "500"},
                {"DMETL", "POSITIONS", "3000", "120"}}));

        InfrastructureResourcePanelVO panels = scannerFor(new FixedResolver(), connection,
                InfrastructureProductType.ORACLE)
                .databaseDetailPanels(source(InfrastructureProductType.ORACLE),
                        target(InfrastructureProductType.ORACLE,
                                InfrastructureResourceType.DATABASE, "ORCLPDB"));

        assertEquals("DATABASE_PANEL_ORA", panels.getPanelKind());
        assertEquals(3, panels.getSections().size());
        Map<String, String> summary = entriesOf(panels.getSections().get(1));
        assertEquals("120", summary.get("表数量"));
        assertEquals("7", summary.get("属主数量"));
        InfrastructureResourcePanelVO.Section tables = panels.getSections().get(2);
        assertEquals(Arrays.asList("DMETL", "ORDERS", "12,000", "3.9 MiB"),
                tables.getRows().get(0));
    }

    @Test
    void oracleSchemaPanelsListOwnerTables() throws Exception {
        Connection connection = mock(Connection.class);
        stub(connection, "WHERE owner = ?", panelResult(new String[][]{{"2", "15000", "620"}}));
        stub(connection, "ORDER BY blocks DESC NULLS LAST", panelResult(new String[][]{
                {"ORDERS", "12000", "500"}, {"POSITIONS", "3000", "120"}}));

        InfrastructureResourcePanelVO panels = scannerFor(new FixedResolver(), connection,
                InfrastructureProductType.ORACLE)
                .schemaDetailPanels(source(InfrastructureProductType.ORACLE),
                        target(InfrastructureProductType.ORACLE,
                                InfrastructureResourceType.SCHEMA, "DMETL"));

        assertEquals("DATABASE_SCHEMA_ORA", panels.getPanelKind());
        assertEquals("DMETL", entriesOf(panels.getSections().get(0)).get("属主（Schema）"));
        assertEquals(2, panels.getSections().get(1).getRows().size());
    }

    @Test
    void oracleTablePanelsRenderStatsAndCounts() throws Exception {
        Connection connection = mock(Connection.class);
        stub(connection, "TO_CHAR(last_analyzed", panelResult(
                new String[][]{{"12000", "500", "88", "USERS", "2026-11-28 03:00:00"}}));
        stub(connection, "all_tab_columns", panelResult(new String[][]{{"14"}}));
        stub(connection, "all_indexes", panelResult(new String[][]{{"3"}}));

        InfrastructureResourcePanelVO panels = scannerFor(new FixedResolver(), connection,
                InfrastructureProductType.ORACLE)
                .tableDetailPanels(source(InfrastructureProductType.ORACLE),
                        target(InfrastructureProductType.ORACLE,
                                InfrastructureResourceType.TABLE, "ORDERS"));

        assertEquals("DATABASE_TABLE_ORA", panels.getPanelKind());
        Map<String, String> kv = entriesOf(panels.getSections().get(0));
        assertEquals("12,000", kv.get("行数（估算）"));
        assertEquals("88 B", kv.get("平均行长"));
        assertEquals("USERS", kv.get("表空间"));
        assertEquals("14", kv.get("列数"));
        assertEquals("3", kv.get("索引数"));
    }

    @Test
    void sqlServerTablePanelsRenderStats() throws Exception {
        Connection connection = mock(Connection.class);
        stub(connection, "o.type IN ('U')", panelResult(new String[][]{{"1"}}));
        stub(connection, "reserved_page_count", panelResult(
                new String[][]{{"12000", "8192", "16384"}}));
        stub(connection, "FROM sys.columns", panelResult(new String[][]{{"9"}}));
        stub(connection, "FROM sys.indexes", panelResult(new String[][]{{"2"}}));

        InfrastructureResourcePanelVO panels = scannerFor(new FixedResolver(), connection,
                InfrastructureProductType.SQLSERVER)
                .tableDetailPanels(source(InfrastructureProductType.SQLSERVER),
                        target(InfrastructureProductType.SQLSERVER,
                                InfrastructureResourceType.TABLE, "ORDERS"));

        assertEquals("DATABASE_TABLE_MSSQL", panels.getPanelKind());
        Map<String, String> kv = entriesOf(panels.getSections().get(0));
        assertEquals("12,000", kv.get("行数（估算）"));
        assertEquals("8.0 KiB", kv.get("数据体量"));
        assertEquals("16.0 KiB", kv.get("预留体量"));
        assertEquals("9", kv.get("列数"));
        assertEquals("2", kv.get("索引数"));
    }

    @Test
    void unusableStructureMetadataDoesNotAbortFingerprint() {
        // 产线 2.0.371 实测：PG 表达式索引的 pg_get_indexdef(pretty=true) 带换行 →
        // requireToken 抛 IllegalArgumentException → 整源 FAILED（重启后 176 次）。
        // 2.0.372：SQL 改 pretty=false，且非法标识符只跳过该表指纹、不中断扫描。
        io.github.dengmeiluan.infra.scanner.DatabaseTableStructureFingerprint fingerprint =
                io.github.dengmeiluan.infra.scanner.DatabaseTableStructureFingerprint.create();
        assertFalse(InfrastructureDatabaseResourceScanner.fingerprintIndexColumn(
                        fingerprint, "idx_expr", false, false, 1,
                        "lower((name)::text)" + (char) 10, null),
                "带控制字符的索引表达式必须降级（false），不得抛异常中断整库扫描");
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < 2_100; i++) {
            huge.append('x');
        }
        assertFalse(InfrastructureDatabaseResourceScanner.fingerprintIndexColumn(
                        fingerprint, "idx_huge", false, false, 1, huge.toString(), null),
                "超长表达式同样降级，不中断扫描");
        assertTrue(InfrastructureDatabaseResourceScanner.fingerprintIndexColumn(
                        fingerprint, "idx_ok", false, false, 1, "amount", null),
                "正常索引签名照常收录");
    }

    // ──── 扫描产出 SCHEMA（声明=产出） ────

    @Test
    void oracleScanEmitsSchemasAlongsideTables() throws Exception {
        Connection connection = mock(Connection.class);
        java.sql.Statement database = mock(java.sql.Statement.class);
        java.sql.Statement schemas = mock(java.sql.Statement.class);
        java.sql.Statement tables = mock(java.sql.Statement.class);
        ResultSet databaseRows = panelResult(new String[][]{{"DMETL"}});
        ResultSet schemaRows = panelResult(new String[][]{{"DMETL"}, {"REPORT"}});
        ResultSet tableRows = panelResult(new String[][]{
                {"DMETL", "ORDERS"}, {"REPORT", "DAILY"}});
        when(database.executeQuery(InfrastructureDatabaseResourceScanner.ORACLE_CURRENT_SCHEMA_SQL))
                .thenReturn(databaseRows);
        when(schemas.executeQuery(InfrastructureDatabaseResourceScanner.ORACLE_SCHEMAS_SQL))
                .thenReturn(schemaRows);
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.ORACLE_TABLES_SQL))
                .thenReturn(tableRows);
        when(connection.createStatement()).thenReturn(database, schemas, tables);

        InfrastructureSource oracle = source(InfrastructureProductType.ORACLE);
        FixedResolver resolver = new FixedResolver();
        resolver.resolved = resolved(oracle, "jdbc:oracle:thin:@//db.test:1521/ORCL");
        InfrastructureScanBatch batch = scanner(resolver, connection).scan(oracle,
                EnumSet.of(InfrastructureResourceType.DATABASE,
                        InfrastructureResourceType.SCHEMA,
                        InfrastructureResourceType.TABLE));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        long schemaCount = batch.getResources().stream()
                .filter(r -> r.getResourceType() == InfrastructureResourceType.SCHEMA)
                .count();
        assertEquals(2, schemaCount, "声明的 SCHEMA 必须真实产出（DMETL/REPORT）");
    }

    @Test
    void sqlServerScanEmitsSchemasAlongsideTables() throws Exception {
        Connection connection = mock(Connection.class);
        java.sql.Statement database = mock(java.sql.Statement.class);
        java.sql.Statement schemas = mock(java.sql.Statement.class);
        java.sql.Statement tables = mock(java.sql.Statement.class);
        ResultSet databaseRows = panelResult(new String[][]{{"etl_qa"}});
        ResultSet schemaRows = panelResult(new String[][]{{"dbo"}, {"etl"}});
        ResultSet tableRows = panelResult(new String[][]{
                {"dbo", "ORDERS"}, {"etl", "DAILY"}});
        when(database.executeQuery(
                InfrastructureDatabaseResourceScanner.SQLSERVER_CURRENT_DATABASE_SQL))
                .thenReturn(databaseRows);
        when(schemas.executeQuery(InfrastructureDatabaseResourceScanner.SQLSERVER_SCHEMAS_SQL))
                .thenReturn(schemaRows);
        when(tables.executeQuery(InfrastructureDatabaseResourceScanner.SQLSERVER_TABLES_SQL))
                .thenReturn(tableRows);
        when(connection.createStatement()).thenReturn(database, schemas, tables);

        InfrastructureSource sqlServer = source(InfrastructureProductType.SQLSERVER);
        FixedResolver resolver = new FixedResolver();
        resolver.resolved = resolved(sqlServer,
                "jdbc:sqlserver://db.test:1433;databaseName=etl_qa");
        InfrastructureScanBatch batch = scanner(resolver, connection).scan(sqlServer,
                EnumSet.of(InfrastructureResourceType.DATABASE,
                        InfrastructureResourceType.SCHEMA,
                        InfrastructureResourceType.TABLE));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals(2, batch.getResources().stream()
                .filter(r -> r.getResourceType() == InfrastructureResourceType.SCHEMA)
                .count());
    }
}

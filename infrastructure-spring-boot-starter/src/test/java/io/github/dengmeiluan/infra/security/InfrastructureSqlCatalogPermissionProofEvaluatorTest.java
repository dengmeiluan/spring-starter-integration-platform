package io.github.dengmeiluan.infra.security;

import io.github.dengmeiluan.infra.core.ConnectionVerificationContext;
import io.github.dengmeiluan.infra.model.PermissionProofFact;
import io.github.dengmeiluan.infra.registry.InfrastructureProductCapabilityRegistry;
import io.github.dengmeiluan.infra.registry.InfrastructureProductDescriptor;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static io.github.dengmeiluan.infra.security.InfrastructureSqlCatalogPermissionProofEvaluator.DATABASE_PRIVILEGES_SQL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

class InfrastructureSqlCatalogPermissionProofEvaluatorTest {

    private static final Instant PROVED_AT = Instant.parse("2026-07-31T04:00:00Z");
    private static final Duration TTL = Duration.ofHours(24);
    private static final InfrastructureProductCapabilityRegistry REGISTRY =
            new InfrastructureProductCapabilityRegistry();

    private final InfrastructureSqlCatalogPermissionProofEvaluator evaluator =
            new InfrastructureSqlCatalogPermissionProofEvaluator(TTL);

    @Test
    void supportsExactlySqlCatalogDescriptors() {
        for (String productKey : REGISTRY.productKeys()) {
            InfrastructureProductDescriptor descriptor = REGISTRY.describe(productKey);
            assertEquals("SQL_CATALOG".equals(descriptor.getPermissionProofKind()),
                    evaluator.supports(descriptor), productKey);
        }
    }

    @Test
    void mysqlSelectOnlyGrantsProveObserveOnly() throws Exception {
        Connection connection = mysqlConnection(
                "GRANT USAGE ON *.* TO `reader`@`%`",
                "GRANT SELECT, SHOW VIEW ON `demo`.* TO `reader`@`%`");

        PermissionProofFact fact = evaluator.evaluate(mysql(), connection, context());

        assertEquals(PermissionProofFact.PROVEN_OBSERVE_ONLY, fact.getProofStatus());
        assertEquals(Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"), fact.getEvidenceCodes());
        assertEquals(PROVED_AT, fact.getProvedAt());
        assertEquals(PROVED_AT.plus(TTL), fact.getExpiresAt());
        verify(connection).setReadOnly(true);
    }

    @Test
    void mysqlWriteGrantsProveReadWrite() throws Exception {
        String[] writeGrants = {
                "GRANT SELECT, UPDATE ON `demo`.* TO `writer`@`%`",
                "GRANT INSERT ON `demo`.* TO `writer`@`%`",
                "GRANT DELETE ON `demo`.* TO `writer`@`%`",
                "GRANT ALL PRIVILEGES ON *.* TO `writer`@`%`"
        };
        for (String grant : writeGrants) {
            PermissionProofFact fact = evaluator.evaluate(
                    mysql(), mysqlConnection(grant), context());
            assertEquals(PermissionProofFact.PROVEN_READ_WRITE, fact.getProofStatus(), grant);
            assertTrue(fact.getEvidenceCodes().contains("WRITE_ALLOWED"), grant);
        }
    }

    @Test
    void mysqlAdminGrantsProveReadWrite() throws Exception {
        String[] adminGrants = {
                "GRANT SUPER ON *.* TO `admin`@`%`",
                "GRANT SELECT ON `demo`.* TO `admin`@`%` WITH GRANT OPTION"
        };
        for (String grant : adminGrants) {
            PermissionProofFact fact = evaluator.evaluate(
                    mysql(), mysqlConnection(grant), context());
            assertEquals(PermissionProofFact.PROVEN_READ_WRITE, fact.getProofStatus(), grant);
            assertTrue(fact.getEvidenceCodes().contains("ADMIN_GRANT_PRESENT"), grant);
        }
    }

    @Test
    void mysqlUnknownGrantEvidenceNeverProvesReadOnly() throws Exception {
        String[][] ambiguousGrantSets = {
                {"GRANT EXECUTE ON PROCEDURE `demo`.`p` TO `reader`@`%`"},
                {"SOMETHING UNEXPECTED"},
                {}
        };
        for (String[] grants : ambiguousGrantSets) {
            PermissionProofFact fact = evaluator.evaluate(
                    mysql(), mysqlConnection(grants), context());
            assertEquals(PermissionProofFact.UNPROVEN, fact.getProofStatus(),
                    Arrays.toString(grants));
            assertEquals("GRANT_EVIDENCE_AMBIGUOUS", fact.getReasonCode(),
                    Arrays.toString(grants));
        }
    }

    @Test
    void jdbcFailuresYieldUnprovenWithoutLeakingDetails() throws Exception {
        Connection connection = mock(Connection.class);
        when(connection.createStatement())
                .thenThrow(new SQLException("synthetic-host-10.9.8.7 refused"));

        PermissionProofFact fact = evaluator.evaluate(mysql(), connection, context());

        assertEquals(PermissionProofFact.UNPROVEN, fact.getProofStatus());
        assertEquals("PROOF_QUERY_FAILED", fact.getReasonCode());
        assertFalse(fact.toString().contains("synthetic-host"));

        PermissionProofFact nullFact = evaluator.evaluate(mysql(), null, context());
        assertEquals(PermissionProofFact.UNPROVEN, nullFact.getProofStatus());
        assertEquals("PROOF_QUERY_FAILED", nullFact.getReasonCode());
    }

    /**
     * 2.0.40 误报回归(用户实证 2026-08-24):ops_readonly 的真实授权集——
     * SELECT/LOCK TABLES/SHOW VIEW + PROCESS/REPLICATION SLAVE/CLIENT/XA_RECOVER_ADMIN——
     * 是纯只读运维账号,必须判 PROVEN_OBSERVE_ONLY。此前 LOCK TABLES 被归入写权限、
     * PROCESS/REPLICATION 被归入 admin 集,误报 PROVEN_READ_WRITE 触发凭据红线阻断。
     */
    /**
     * 2.0.40 补充:未知权限"单出现"时仍 fail closed——整套授权只有未知词、
     * 连 SELECT 都没证到,不得判只读(保持既有安全语义:无读证据即 UNPROVEN)。
     * 与 ops_readonly 场景的区别:那里 SELECT 已证、未知词只是伴随。
     */
    @Test
    void mysqlSolelyUnknownGrantStillFailsClosed() throws Exception {
        PermissionProofFact fact = evaluator.evaluate(mysql(),
                mysqlConnection("GRANT EXECUTE ON PROCEDURE `demo`.`p` TO `reader`@`%`"),
                context());
        assertEquals(PermissionProofFact.UNPROVEN, fact.getProofStatus());
    }

    @Test
    void mysqlOpsReadonlyGrantSetProvesObserveOnly() throws Exception {
        Connection connection = mysqlConnection(
                "GRANT PROCESS, REPLICATION SLAVE, REPLICATION CLIENT ON *.* TO `ops_readonly`@`%`",
                "GRANT XA_RECOVER_ADMIN ON *.* TO `ops_readonly`@`%`",
                "GRANT SELECT, LOCK TABLES, SHOW VIEW ON `spider`.* TO `ops_readonly`@`%`",
                "GRANT SELECT, LOCK TABLES, SHOW VIEW ON `dmdc_edb`.* TO `ops_readonly`@`%`");

        PermissionProofFact fact = evaluator.evaluate(mysql(), connection, context());

        assertEquals(PermissionProofFact.PROVEN_OBSERVE_ONLY, fact.getProofStatus(),
                "纯只读运维账号(SELECT+LOCK TABLES+PROCESS/REPLICATION)不得误判为读写");
        assertTrue(fact.getEvidenceCodes().contains("SELECT_ALLOWED"));
        assertTrue(fact.getEvidenceCodes().contains("WRITE_DENIED"));
    }

    @Test
    void mysqlEvaluatorExecutesOnlyShowGrants() throws Exception {
        Connection connection = mysqlConnection(
                "GRANT SELECT ON `demo`.* TO `reader`@`%`");

        evaluator.evaluate(mysql(), connection, context());

        Statement statement = connection.createStatement();
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(statement, atLeastOnce()).executeQuery(captor.capture());
        for (String sql : captor.getAllValues()) {
            assertEquals("SHOW GRANTS", sql);
        }
    }

    /**
     * 2.0.41 PG 误报回归(polarpg_price_conn 实证):TEMP 是 PG 默认授予 PUBLIC 的
     * 会话级临时表权限——create=false/temp=true 的纯只读账号必须判 OBSERVE_ONLY。
     * 此前 temp 判写导致全部 PG 连接 100% 误伤为 PROVEN_READ_WRITE。
     */
    @Test
    void postgresTempOnlyDatabasePrivilegeProvesObserveOnly() throws Exception {
        Connection connection = postgresConnection(false, new String[]{"SELECT"}, false, false);
        // 覆盖 database 探针行:CREATE=false, TEMP=true(PG 默认 PUBLIC 即如此)
        Statement statement = connection.createStatement();
        doReturn(singleBooleanRow(false, true)).when(statement)
                .executeQuery(DATABASE_PRIVILEGES_SQL);

        PermissionProofFact fact = evaluator.evaluate(postgres(), connection, context());

        assertEquals(PermissionProofFact.PROVEN_OBSERVE_ONLY, fact.getProofStatus(),
                "TEMP(PUBLIC 默认)不得判写");
        assertTrue(fact.getEvidenceCodes().contains("WRITE_DENIED"));
    }

    @Test
    void postgresSelectOnlyPrivilegesProveObserveOnly() throws Exception {
        Connection connection = postgresConnection(false, new String[]{"SELECT"}, false, false);

        PermissionProofFact fact = evaluator.evaluate(postgres(), connection, context());

        assertEquals(PermissionProofFact.PROVEN_OBSERVE_ONLY, fact.getProofStatus());
        assertEquals(Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"), fact.getEvidenceCodes());
        verify(connection).setReadOnly(true);
    }

    @Test
    void postgresWritePrivilegesProveReadWrite() throws Exception {
        PermissionProofFact tableWrite = evaluator.evaluate(postgres(),
                postgresConnection(false, new String[]{"SELECT", "UPDATE"}, false, false),
                context());
        assertEquals(PermissionProofFact.PROVEN_READ_WRITE, tableWrite.getProofStatus());
        assertTrue(tableWrite.getEvidenceCodes().contains("WRITE_ALLOWED"));

        PermissionProofFact databaseWrite = evaluator.evaluate(postgres(),
                postgresConnection(false, new String[]{"SELECT"}, true, false),
                context());
        assertEquals(PermissionProofFact.PROVEN_READ_WRITE, databaseWrite.getProofStatus());
        assertTrue(databaseWrite.getEvidenceCodes().contains("WRITE_ALLOWED"));
    }

    @Test
    void postgresElevatedRoleOrInheritanceProvesAdminGrant() throws Exception {
        Connection elevated = postgresConnection(true, new String[]{"SELECT"}, false, false);
        PermissionProofFact roleFact = evaluator.evaluate(postgres(), elevated, context());
        assertEquals(PermissionProofFact.PROVEN_READ_WRITE, roleFact.getProofStatus());
        assertTrue(roleFact.getEvidenceCodes().contains("ADMIN_GRANT_PRESENT"));

        // 301 批收窄后：成员资格仅在被授予角色带升权旗标时判 admin
        Connection inherited = postgresConnection(false, new String[]{"SELECT"}, false, false);
        stubMembership(inherited, membershipRows("app_admin", true, false));
        PermissionProofFact membershipFact = evaluator.evaluate(postgres(), inherited, context());
        assertEquals(PermissionProofFact.PROVEN_READ_WRITE, membershipFact.getProofStatus());
        assertTrue(membershipFact.getEvidenceCodes().contains("ADMIN_GRANT_PRESENT"));
    }

    @Test
    void postgresEvaluatorExecutesOnlyCatalogSelects() throws Exception {
        Connection connection = postgresConnection(false, new String[]{"SELECT"}, false, false);

        evaluator.evaluate(postgres(), connection, context());

        Statement statement = connection.createStatement();
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(statement, atLeastOnce()).executeQuery(captor.capture());
        assertFalse(captor.getAllValues().isEmpty());
        Set<String> whitelist = new HashSet<>(Arrays.asList(
                InfrastructureSqlCatalogPermissionProofEvaluator.ROLE_FLAGS_SQL,
                InfrastructureSqlCatalogPermissionProofEvaluator.TABLE_PRIVILEGES_SQL,
                InfrastructureSqlCatalogPermissionProofEvaluator.DATABASE_PRIVILEGES_SQL,
                InfrastructureSqlCatalogPermissionProofEvaluator.SCHEMA_PRIVILEGES_SQL,
                InfrastructureSqlCatalogPermissionProofEvaluator.COLUMN_PRIVILEGES_SQL,
                InfrastructureSqlCatalogPermissionProofEvaluator.SEQUENCE_PRIVILEGES_SQL,
                InfrastructureSqlCatalogPermissionProofEvaluator.ROUTINE_PRIVILEGES_SQL,
                InfrastructureSqlCatalogPermissionProofEvaluator.ROLE_MEMBERSHIP_SQL));
        for (String sql : captor.getAllValues()) {
            assertTrue(sql.startsWith("SELECT "), sql);
            assertTrue(whitelist.contains(sql), sql);
        }
    }

    @Test
    void unsupportedSqlDialectFailsClosedWithoutTouchingConnection() throws Exception {
        Connection connection = mock(Connection.class);

        PermissionProofFact fact = evaluator.evaluate(
                REGISTRY.describe("ORACLE"), connection, context());

        assertEquals(PermissionProofFact.UNPROVEN, fact.getProofStatus());
        assertEquals("PROOF_DIALECT_UNSUPPORTED", fact.getReasonCode());
        verify(connection, never()).createStatement();
    }

    @Test
    void evaluatorNeverIssuesWriteConsumeOrAckCalls() throws Exception {
        Connection mysqlConnection = mysqlConnection(
                "GRANT SELECT ON `demo`.* TO `reader`@`%`");
        evaluator.evaluate(mysql(), mysqlConnection, context());
        Statement mysqlStatement = mysqlConnection.createStatement();
        verify(mysqlStatement, never()).executeUpdate(anyString());
        verify(mysqlStatement, never()).execute(anyString());
        verify(mysqlStatement, never()).addBatch(anyString());
        verify(mysqlConnection, never()).prepareStatement(anyString());
        verify(mysqlConnection, never()).prepareCall(anyString());
        verify(mysqlConnection, never()).commit();

        Connection postgresConnection =
                postgresConnection(false, new String[]{"SELECT"}, false, false);
        evaluator.evaluate(postgres(), postgresConnection, context());
        Statement postgresStatement = postgresConnection.createStatement();
        verify(postgresStatement, never()).executeUpdate(anyString());
        verify(postgresStatement, never()).execute(anyString());
        verify(postgresStatement, never()).addBatch(anyString());
        verify(postgresConnection, never()).prepareStatement(anyString());
        verify(postgresConnection, never()).prepareCall(anyString());
        verify(postgresConnection, never()).commit();
    }

    private static InfrastructureProductDescriptor mysql() {
        return REGISTRY.describe("MYSQL");
    }

    private static InfrastructureProductDescriptor postgres() {
        return REGISTRY.describe("POSTGRESQL");
    }

    private static ConnectionVerificationContext context() {
        Clock clock = Clock.fixed(PROVED_AT, ZoneOffset.UTC);
        return new ConnectionVerificationContext("req-proof", "job-proof",
                PROVED_AT.plusSeconds(300), () -> false, clock);
    }

    private static Connection mysqlConnection(String... grants) throws Exception {
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        ResultSet resultSet = mock(ResultSet.class);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery(anyString())).thenReturn(resultSet);
        final int[] cursor = {-1};
        when(resultSet.next()).thenAnswer(invocation -> ++cursor[0] < grants.length);
        when(resultSet.getString(1)).thenAnswer(invocation -> grants[cursor[0]]);
        return connection;
    }

    private static Connection postgresConnection(boolean roleFlag,
                                                 String[] tablePrivileges,
                                                 boolean databasePrivilege,
                                                 boolean schemaPrivilege) throws Exception {
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(connection.createStatement()).thenReturn(statement);

        ResultSet role = singleBooleanRow(roleFlag, roleFlag, roleFlag, roleFlag, roleFlag);
        ResultSet tables = stringRows(tablePrivileges);
        ResultSet database = singleBooleanRow(databasePrivilege, databasePrivilege);
        ResultSet schemas = singleBooleanRow(schemaPrivilege);
        ResultSet columns = stringRows(new String[0]);
        ResultSet sequences = stringRows(new String[0]);
        ResultSet routines = stringRows(new String[0]);
        ResultSet memberships = stringRows(new String[0]);
        when(statement.executeQuery(InfrastructureSqlCatalogPermissionProofEvaluator.ROLE_FLAGS_SQL))
                .thenReturn(role);
        when(statement.executeQuery(InfrastructureSqlCatalogPermissionProofEvaluator.TABLE_PRIVILEGES_SQL))
                .thenReturn(tables);
        when(statement.executeQuery(InfrastructureSqlCatalogPermissionProofEvaluator.DATABASE_PRIVILEGES_SQL))
                .thenReturn(database);
        when(statement.executeQuery(InfrastructureSqlCatalogPermissionProofEvaluator.SCHEMA_PRIVILEGES_SQL))
                .thenReturn(schemas);
        when(statement.executeQuery(InfrastructureSqlCatalogPermissionProofEvaluator.COLUMN_PRIVILEGES_SQL))
                .thenReturn(columns);
        when(statement.executeQuery(InfrastructureSqlCatalogPermissionProofEvaluator.SEQUENCE_PRIVILEGES_SQL))
                .thenReturn(sequences);
        when(statement.executeQuery(InfrastructureSqlCatalogPermissionProofEvaluator.ROUTINE_PRIVILEGES_SQL))
                .thenReturn(routines);
        when(statement.executeQuery(InfrastructureSqlCatalogPermissionProofEvaluator.ROLE_MEMBERSHIP_SQL))
                .thenReturn(memberships);
        return connection;
    }

    private static ResultSet singleBooleanRow(boolean... values) throws Exception {
        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.next()).thenReturn(true, false);
        for (int index = 0; index < values.length; index++) {
            when(resultSet.getBoolean(index + 1)).thenReturn(values[index]);
        }
        return resultSet;
    }

    private static ResultSet stringRows(String[] values) throws Exception {
        ResultSet resultSet = mock(ResultSet.class);
        final int[] index = {-1};
        when(resultSet.next()).thenAnswer(invocation -> ++index[0] < values.length);
        when(resultSet.getString(1)).thenAnswer(invocation -> values[index[0]]);
        return resultSet;
    }

    /**
     * 301 批：角色成员资格查询行——列序为
     * rolname, rolsuper, rolcreatedb, rolcreaterole, rolreplication, rolbypassrls,
     * 角色表级写权限存在性（EXISTS role_table_grants）。
     */
    private static ResultSet membershipRows(String roleName, boolean elevatedFlags,
                                            boolean tableWrite) throws Exception {
        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.next()).thenReturn(roleName != null, false);
        when(resultSet.getString(1)).thenReturn(roleName);
        for (int index = 2; index <= 6; index++) {
            when(resultSet.getBoolean(index)).thenReturn(elevatedFlags);
        }
        when(resultSet.getBoolean(7)).thenReturn(tableWrite);
        return resultSet;
    }

    private static void stubMembership(Connection connection, ResultSet rows) throws Exception {
        Statement statement = connection.createStatement();
        doReturn(rows).when(statement)
                .executeQuery(InfrastructureSqlCatalogPermissionProofEvaluator.ROLE_MEMBERSHIP_SQL);
    }

    // ------------------------------------------------------------------
    // 301 批：PG 角色成员资格收窄/序列/routine 与 MySQL 列级权限回归。
    // ------------------------------------------------------------------

    @Test
    void postgresRoleMembershipWithoutElevatedFlagsOrWritesIsIgnored() throws Exception {
        // 产线 301 实证：任意 pg_auth_members 成员资格曾被一刀切判 admin →
        // 纯只读账号（成员角色无旗标、无表级写权限）被误判读写。现在无任何
        // 升权证据的成员资格必须被忽略，账号按其自身权限判只读。
        Connection connection = postgresConnection(false, new String[]{"SELECT"}, false, false);
        stubMembership(connection, membershipRows("app_reader", false, false));

        PermissionProofFact fact = evaluator.evaluate(postgres(), connection, context());

        assertEquals(PermissionProofFact.PROVEN_OBSERVE_ONLY, fact.getProofStatus(),
                "无旗标无写权限的成员资格不得判 admin/写");
        assertTrue(fact.getEvidenceCodes().contains("WRITE_DENIED"));
    }

    @Test
    void postgresRoleMembershipWithElevatedFlagStillProvesAdmin() throws Exception {
        Connection connection = postgresConnection(false, new String[]{"SELECT"}, false, false);
        stubMembership(connection, membershipRows("app_admin", true, false));

        PermissionProofFact fact = evaluator.evaluate(postgres(), connection, context());

        assertEquals(PermissionProofFact.PROVEN_READ_WRITE, fact.getProofStatus());
        assertTrue(fact.getEvidenceCodes().contains("ADMIN_GRANT_PRESENT"));
    }

    @Test
    void postgresRoleMembershipWithTableWriteGrantsProvesReadWrite() throws Exception {
        Connection connection = postgresConnection(false, new String[]{"SELECT"}, false, false);
        stubMembership(connection, membershipRows("app_writer", false, true));

        PermissionProofFact fact = evaluator.evaluate(postgres(), connection, context());

        assertEquals(PermissionProofFact.PROVEN_READ_WRITE, fact.getProofStatus());
        assertTrue(fact.getEvidenceCodes().contains("WRITE_ALLOWED"));
        assertFalse(fact.getEvidenceCodes().contains("ADMIN_GRANT_PRESENT"));
    }

    /**
     * 产线 301 实证：pg_dump 只读配方 GRANT USAGE,SELECT ON ALL SEQUENCES 直接
     * 中招——序列 USAGE 只服务 nextval 序号读取一致性，不构成表数据写。
     */
    @Test
    void postgresSequenceUsageProvesObserveOnly() throws Exception {
        Connection connection = postgresConnection(false, new String[]{"SELECT"}, false, false);
        Statement statement = connection.createStatement();
        doReturn(stringRows(new String[]{"USAGE"})).when(statement)
                .executeQuery(InfrastructureSqlCatalogPermissionProofEvaluator.SEQUENCE_PRIVILEGES_SQL);

        PermissionProofFact fact = evaluator.evaluate(postgres(), connection, context());

        assertEquals(PermissionProofFact.PROVEN_OBSERVE_ONLY, fact.getProofStatus(),
                "序列 USAGE 不得判写");
        assertTrue(fact.getEvidenceCodes().contains("WRITE_DENIED"));
    }

    @Test
    void postgresSequenceUpdateStillProvesReadWrite() throws Exception {
        Connection connection = postgresConnection(false, new String[]{"SELECT"}, false, false);
        Statement statement = connection.createStatement();
        doReturn(stringRows(new String[]{"UPDATE"})).when(statement)
                .executeQuery(InfrastructureSqlCatalogPermissionProofEvaluator.SEQUENCE_PRIVILEGES_SQL);

        PermissionProofFact fact = evaluator.evaluate(postgres(), connection, context());

        assertEquals(PermissionProofFact.PROVEN_READ_WRITE, fact.getProofStatus());
        assertTrue(fact.getEvidenceCodes().contains("WRITE_ALLOWED"));
    }

    @Test
    void postgresRoutineExecuteRowsNeverBlockReadOnly() throws Exception {
        // PUBLIC EXECUTE 是 PG 默认 ACL——此前任意 routine_privileges 行即
        // ambiguous → 全部 PG 只读账号 fail closed 卡死在 UNPROVEN。
        Connection connection = postgresConnection(false, new String[]{"SELECT"}, false, false);
        Statement statement = connection.createStatement();
        doReturn(stringRows(new String[]{"EXECUTE", "EXECUTE"})).when(statement)
                .executeQuery(InfrastructureSqlCatalogPermissionProofEvaluator.ROUTINE_PRIVILEGES_SQL);

        PermissionProofFact fact = evaluator.evaluate(postgres(), connection, context());

        assertEquals(PermissionProofFact.PROVEN_OBSERVE_ONLY, fact.getProofStatus(),
                "routine EXECUTE(含 PUBLIC 默认)不得产生 ambiguous/写");
        assertTrue(fact.getEvidenceCodes().contains("WRITE_DENIED"));
    }

    /**
     * 红线缺口补漏：列级权限形如 GRANT SELECT (id), INSERT (name) ON ...——
     * 剥括号后按基础词分类，表级 SELECT + 列级 INSERT 不得误判只读交付。
     */
    @Test
    void mysqlColumnLevelWriteGrantProvesReadWrite() throws Exception {
        Connection connection = mysqlConnection(
                "GRANT SELECT (id) ON `demo`.`t` TO `writer`@`%`",
                "GRANT INSERT (name, addr) ON `demo`.`t` TO `writer`@`%`");

        PermissionProofFact fact = evaluator.evaluate(mysql(), connection, context());

        assertEquals(PermissionProofFact.PROVEN_READ_WRITE, fact.getProofStatus(),
                "列级 INSERT 必须判写");
        assertTrue(fact.getEvidenceCodes().contains("WRITE_ALLOWED"));
    }

    @Test
    void mysqlColumnLevelReadGrantStaysObserveOnly() throws Exception {
        Connection connection = mysqlConnection(
                "GRANT SELECT (id), SHOW VIEW ON `demo`.* TO `reader`@`%`");

        PermissionProofFact fact = evaluator.evaluate(mysql(), connection, context());

        assertEquals(PermissionProofFact.PROVEN_OBSERVE_ONLY, fact.getProofStatus());
        assertTrue(fact.getEvidenceCodes().contains("WRITE_DENIED"));
    }
}

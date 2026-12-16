package io.github.dengmeiluan.infra.security;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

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
import io.github.dengmeiluan.infra.entity.InfraConnectionPermissionProof;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionPermissionProofMapper;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

/**
 * PermissionProofTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureSqlCatalogPermissionProofEvaluatorTest
 * @see InfrastructurePermissionProofServiceTest
 */
@Suite
@SelectClasses({PermissionProofTests.InfrastructureSqlCatalogPermissionProofEvaluatorTest.class, PermissionProofTests.InfrastructurePermissionProofServiceTest.class})
public final class PermissionProofTests {
    private PermissionProofTests() {
    }

    // ──── InfrastructureSqlCatalogPermissionProofEvaluatorTest ────

    static class InfrastructureSqlCatalogPermissionProofEvaluatorTest {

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


    // ──── InfrastructurePermissionProofServiceTest ────

    static class InfrastructurePermissionProofServiceTest {

        private static final Instant PROVED_AT = Instant.parse("2026-07-31T06:00:00Z");
        private static final Duration PROOF_TTL = Duration.ofHours(24);

        private final InfrastructureConnectionPermissionProofMapper mapper =
                mock(InfrastructureConnectionPermissionProofMapper.class);
        private final PermissionProofEvaluator evaluator = mock(PermissionProofEvaluator.class);
        private final Connection jdbcConnection = mock(Connection.class);
        private final InfrastructurePermissionProofService service = new InfrastructurePermissionProofService(
                mapper,
                new InfrastructureProductCapabilityRegistry(),
                Collections.singletonList(evaluator));

        @Test
        void proveAndStoreRunsSupportingEvaluatorAndUpsertsRowKeyedByConnectionAndDomain() {
            ResolvedInfrastructureConnection resolved = connection("MYSQL");
            PermissionProofFact fact = PermissionProofFact.provenObserveOnly(
                    Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"),
                    PROVED_AT, PROVED_AT.plus(PROOF_TTL));
            when(evaluator.supports(any())).thenReturn(true);
            when(evaluator.evaluate(any(), eq(jdbcConnection), any())).thenReturn(fact);

            PermissionProofFact stored = service.proveAndStore(
                    resolved, "PROD", jdbcConnection, context());

            assertSame(fact, stored);
            ArgumentCaptor<InfraConnectionPermissionProof> captor =
                    ArgumentCaptor.forClass(InfraConnectionPermissionProof.class);
            verify(mapper).upsertProof(captor.capture());
            InfraConnectionPermissionProof row = captor.getValue();
            assertEquals("connection-id", row.getConnectionId());
            assertEquals("PROD", row.getCredentialDomain());
            assertEquals("MYSQL", row.getProductType());
            assertEquals("PROVEN_OBSERVE_ONLY", row.getProofStatus());
            assertEquals("SELECT_ALLOWED,WRITE_DENIED", row.getEvidenceCodes());
            assertEquals("SQL_CATALOG", row.getProofSource());
            // Proof TTL contract: expires_at = proved_at + 24h for PROVEN_* facts.
            assertEquals(toLocal(PROVED_AT), row.getProvedAt());
            assertEquals(toLocal(PROVED_AT.plus(PROOF_TTL)), row.getExpiresAt());
        }

        @Test
        void nonSqlCatalogProductsAreStoredUnverifiableWithoutConsultingEvaluators() {
            ResolvedInfrastructureConnection resolved = connection("REDIS");

            PermissionProofFact stored = service.proveAndStore(
                    resolved, "TEST", jdbcConnection, context());

            assertEquals("UNVERIFIABLE", stored.getProofStatus());
            assertEquals("PRODUCT_PROOF_UNSUPPORTED", stored.getReasonCode());
            verify(evaluator, never()).supports(any());
            verify(evaluator, never()).evaluate(any(), any(), any());
            ArgumentCaptor<InfraConnectionPermissionProof> captor =
                    ArgumentCaptor.forClass(InfraConnectionPermissionProof.class);
            verify(mapper).upsertProof(captor.capture());
            assertEquals("UNVERIFIABLE", captor.getValue().getProofStatus());
            assertEquals("PRODUCT_PROOF_UNSUPPORTED", captor.getValue().getReasonCode());
        }

        @Test
        void currentProofRestoresUnexpiredProvenRowAsFact() {
            InfraConnectionPermissionProof row = new InfraConnectionPermissionProof();
            row.setConnectionId("connection-id");
            row.setCredentialDomain("PROD");
            row.setProofStatus("PROVEN_OBSERVE_ONLY");
            row.setEvidenceCodes("SELECT_ALLOWED,WRITE_DENIED");
            row.setProvedAt(toLocal(PROVED_AT));
            row.setExpiresAt(toLocal(PROVED_AT.plus(PROOF_TTL)));
            when(mapper.selectByConnectionAndDomain("connection-id", "PROD")).thenReturn(row);

            PermissionProofFact fact = service.currentProof(
                    "connection-id", "PROD", PROVED_AT.plusSeconds(3600));

            assertEquals("PROVEN_OBSERVE_ONLY", fact.getProofStatus());
            assertEquals(Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"), fact.getEvidenceCodes());
            assertEquals(PROVED_AT, fact.getProvedAt());
            assertEquals(PROVED_AT.plus(PROOF_TTL), fact.getExpiresAt());
        }

        @Test
        void currentProofFailsClosedToUnprovenOnExpiredRowAndKeepsTheRow() {
            InfraConnectionPermissionProof row = new InfraConnectionPermissionProof();
            row.setProofStatus("PROVEN_OBSERVE_ONLY");
            row.setEvidenceCodes("SELECT_ALLOWED,WRITE_DENIED");
            row.setProvedAt(toLocal(PROVED_AT));
            row.setExpiresAt(toLocal(PROVED_AT.plusSeconds(60)));
            when(mapper.selectByConnectionAndDomain("connection-id", "PROD")).thenReturn(row);

            PermissionProofFact fact = service.currentProof(
                    "connection-id", "PROD", PROVED_AT.plus(PROOF_TTL));

            assertEquals("UNPROVEN", fact.getProofStatus());
            assertEquals("PROOF_EXPIRED", fact.getReasonCode());
            verify(mapper, never()).deleteExpiredBefore(any());
        }

        @Test
        void currentProofKeepsReadWriteStatusBeyondExpirySoHandoffStaysBlocked() {
            // 可疑点 2 收口（2026-09-05）：写权限证据不随 TTL 过期蒸发——过期
            // PROVEN_READ_WRITE 保留原状态粘滞返回（isExpired=true），分类器与
            // 交付闸门据此维持「已证写→阻断」红线；只读证明仍降级 PROOF_EXPIRED。
            InfraConnectionPermissionProof row = new InfraConnectionPermissionProof();
            row.setProofStatus("PROVEN_READ_WRITE");
            row.setEvidenceCodes("SELECT_ALLOWED,WRITE_ALLOWED");
            row.setProvedAt(toLocal(PROVED_AT));
            row.setExpiresAt(toLocal(PROVED_AT.plusSeconds(60)));
            when(mapper.selectByConnectionAndDomain("connection-id", "PROD")).thenReturn(row);

            PermissionProofFact fact = service.currentProof(
                    "connection-id", "PROD", PROVED_AT.plus(PROOF_TTL));

            assertEquals("PROVEN_READ_WRITE", fact.getProofStatus());
            assertTrue(fact.isExpired(PROVED_AT.plus(PROOF_TTL)));
            assertEquals(PROVED_AT, fact.getProvedAt());
            verify(mapper, never()).deleteExpiredBefore(any());
        }

        @Test
        void currentProofWithoutAnyRowIsUnprovenNotAttempted() {
            when(mapper.selectByConnectionAndDomain(anyString(), anyString())).thenReturn(null);

            PermissionProofFact fact = service.currentProof(
                    "connection-id", "TEST", PROVED_AT);

            assertEquals("UNPROVEN", fact.getProofStatus());
            assertEquals("PROOF_NOT_ATTEMPTED", fact.getReasonCode());
        }

        @Test
        void purgeExpiredDelegatesTheCutoffToTheExpiryBoundedDelete() {
            when(mapper.deleteExpiredBefore(any())).thenReturn(3);

            int purged = service.purgeExpired(PROVED_AT);

            assertEquals(3, purged);
            verify(mapper).deleteExpiredBefore(toLocal(PROVED_AT));
        }

        @Test
        void storeFailuresSurfaceAsUnprovenStoreUnavailableWithoutLeakingExceptionText() {
            ResolvedInfrastructureConnection resolved = connection("MYSQL");
            when(evaluator.supports(any())).thenReturn(true);
            when(evaluator.evaluate(any(), eq(jdbcConnection), any())).thenReturn(
                    PermissionProofFact.provenObserveOnly(
                            Collections.singletonList("SELECT_ALLOWED"),
                            PROVED_AT, PROVED_AT.plus(PROOF_TTL)));
            when(mapper.upsertProof(any())).thenThrow(
                    new RuntimeException("jdbc://secret-host:3306 exploded"));

            PermissionProofFact fact = service.proveAndStore(
                    resolved, "PROD", jdbcConnection, context());

            assertEquals("UNPROVEN", fact.getProofStatus());
            assertEquals("PROOF_STORE_UNAVAILABLE", fact.getReasonCode());
            assertFalse(fact.toString().contains("secret-host"));
        }

        @Test
        void lookupFailuresAlsoFailClosedToStoreUnavailable() {
            when(mapper.selectByConnectionAndDomain(anyString(), anyString())).thenThrow(
                    new RuntimeException("jdbc://secret-host:3306 exploded"));

            PermissionProofFact fact = service.currentProof(
                    "connection-id", "PROD", PROVED_AT);

            assertEquals("UNPROVEN", fact.getProofStatus());
            assertEquals("PROOF_STORE_UNAVAILABLE", fact.getReasonCode());
            assertFalse(fact.toString().contains("secret-host"));
        }

        private static ConnectionVerificationContext context() {
            return new ConnectionVerificationContext(
                    "request-id", "job-id", PROVED_AT.plusSeconds(30),
                    () -> false, Clock.fixed(PROVED_AT, ZoneId.of("UTC")));
        }

        private static LocalDateTime toLocal(Instant instant) {
            return LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
        }

        private static ResolvedInfrastructureConnection connection(String productType) {
            SourceLocator source = new SourceLocator(
                    "connection-id", "source-key", "cn-test", "instance-id", "Synthetic instance",
                    "namespace-id", "Synthetic namespace", "public", "synthetic_conn.properties",
                    "properties", "SYNTHETIC", productType);
            Map<String, String> safeFields = new LinkedHashMap<>();
            safeFields.put("credentialMode", "READ_ONLY_PREFIX");
            return new ResolvedInfrastructureConnection(
                    source, "Synthetic connection", "service.example.test:1234", "synthetic-user",
                    SecretState.AVAILABLE, "SUCCESS", null, safeFields,
                    Collections.singletonMap("password", "synthetic-secret"),
                    Collections.singletonMap("READ_ONLY_PROPERTIES", "synthetic=value"));
        }

        @Test
        void markReachableStoresProvenReachableForNonSqlProductWithoutHigherProof() {
            // 三百批：非 SQL 目录产品（KAFKA 无权限证明评估器）连通探针成功后
            // 落 PROVEN_REACHABLE——分类呈现不再与「SQL 待扫描证明」混装。
            service.markReachableIfUnproven(connection("KAFKA"), "TEST");

            ArgumentCaptor<InfraConnectionPermissionProof> captor =
                    ArgumentCaptor.forClass(InfraConnectionPermissionProof.class);
            verify(mapper).upsertProof(captor.capture());
            assertEquals(PermissionProofFact.PROVEN_REACHABLE, captor.getValue().getProofStatus());
            assertEquals("REACHABILITY_PROVEN", captor.getValue().getReasonCode());
            assertEquals("TEST", captor.getValue().getCredentialDomain());
        }

        @Test
        void markReachableDoesNotDowngradeExistingHigherProof() {
            InfraConnectionPermissionProof existing = new InfraConnectionPermissionProof();
            existing.setProofStatus(PermissionProofFact.PROVEN_READ_WRITE);
            when(mapper.selectByConnectionAndDomain("connection-id", "TEST"))
                    .thenReturn(existing);

            service.markReachableIfUnproven(connection("KAFKA"), "TEST");

            verify(mapper, never()).upsertProof(any());
        }

        @Test
        void markReachableSkipsSqlCatalogProductsManagedByScanner() {
            service.markReachableIfUnproven(connection("MYSQL"), "TEST");

            verify(mapper, never()).upsertProof(any());
        }

        // ------------------------------------------------------------------
        // 301 批：证明账号维度。存量证明不分账号导致 2.0.89 连接标注从 rw 翻转
        // ro 后，旧 rw 账号时代的写证明永久压制新标注——证明落库必须带探针
        // 实际认证账号，读路径发现账号不匹配即 fail closed 降级。
        // ------------------------------------------------------------------

        @Test
        void proveAndStoreRecordsProvenPrincipalOnRow() {
            ResolvedInfrastructureConnection resolved = connection("MYSQL");
            when(evaluator.supports(any())).thenReturn(true);
            when(evaluator.evaluate(any(), eq(jdbcConnection), any())).thenReturn(
                    PermissionProofFact.provenReadWrite(
                            Collections.singletonList("WRITE_ALLOWED"),
                            PROVED_AT, PROVED_AT.plus(PROOF_TTL)));

            service.proveAndStore(resolved, "PROD", jdbcConnection, context(), "ops_readonly");

            ArgumentCaptor<InfraConnectionPermissionProof> captor =
                    ArgumentCaptor.forClass(InfraConnectionPermissionProof.class);
            verify(mapper).upsertProof(captor.capture());
            assertEquals("ops_readonly", captor.getValue().getPrincipal());
        }

        @Test
        void currentProofDowngradesRowWhenStoredPrincipalDiffersFromExpected() {
            InfraConnectionPermissionProof row = new InfraConnectionPermissionProof();
            row.setProofStatus("PROVEN_READ_WRITE");
            row.setEvidenceCodes("SELECT_ALLOWED,WRITE_ALLOWED");
            row.setPrincipal("legacy_rw_user");
            row.setProvedAt(toLocal(PROVED_AT));
            row.setExpiresAt(toLocal(PROVED_AT.plus(PROOF_TTL)));
            when(mapper.selectByConnectionAndDomain("connection-id", "PROD")).thenReturn(row);

            PermissionProofFact fact = service.currentProof(
                    "connection-id", "PROD", "ops_readonly", PROVED_AT.plusSeconds(3600));

            assertEquals("UNPROVEN", fact.getProofStatus());
            assertEquals("PROOF_ACCOUNT_MISMATCH", fact.getReasonCode());
        }

        @Test
        void currentProofKeepsRowWhenStoredPrincipalMatchesExpected() {
            InfraConnectionPermissionProof row = new InfraConnectionPermissionProof();
            row.setProofStatus("PROVEN_READ_WRITE");
            row.setEvidenceCodes("SELECT_ALLOWED,WRITE_ALLOWED");
            row.setPrincipal("ops_readonly");
            row.setProvedAt(toLocal(PROVED_AT));
            row.setExpiresAt(toLocal(PROVED_AT.plus(PROOF_TTL)));
            when(mapper.selectByConnectionAndDomain("connection-id", "PROD")).thenReturn(row);

            PermissionProofFact fact = service.currentProof(
                    "connection-id", "PROD", "ops_readonly", PROVED_AT.plusSeconds(3600));

            assertEquals("PROVEN_READ_WRITE", fact.getProofStatus());
            assertEquals("ops_readonly", fact.getPrincipal());
        }

        @Test
        void currentProofAccountMismatchBeatsReadWriteStickyExpiry() {
            // 账号不匹配的过期写证明绝不能走 RW 粘滞恢复——证据本体归属存疑时
            // fail closed 优先于粘滞语义。
            InfraConnectionPermissionProof row = new InfraConnectionPermissionProof();
            row.setProofStatus("PROVEN_READ_WRITE");
            row.setEvidenceCodes("SELECT_ALLOWED,WRITE_ALLOWED");
            row.setPrincipal("legacy_rw_user");
            row.setProvedAt(toLocal(PROVED_AT));
            row.setExpiresAt(toLocal(PROVED_AT.plusSeconds(60)));
            when(mapper.selectByConnectionAndDomain("connection-id", "PROD")).thenReturn(row);

            PermissionProofFact fact = service.currentProof(
                    "connection-id", "PROD", "ops_readonly", PROVED_AT.plus(PROOF_TTL));

            assertEquals("UNPROVEN", fact.getProofStatus());
            assertEquals("PROOF_ACCOUNT_MISMATCH", fact.getReasonCode());
        }

        @Test
        void currentProofWithoutExpectedPrincipalKeepsLegacyRowIntact() {
            // 期望账号不可得（null）时不做账号比对，遗留行为不变——存量行
            // principal 为空的语义由调用方的遗留降级负责，此处不越权。
            InfraConnectionPermissionProof row = new InfraConnectionPermissionProof();
            row.setProofStatus("PROVEN_READ_WRITE");
            row.setEvidenceCodes("SELECT_ALLOWED,WRITE_ALLOWED");
            row.setProvedAt(toLocal(PROVED_AT));
            row.setExpiresAt(toLocal(PROVED_AT.plus(PROOF_TTL)));
            when(mapper.selectByConnectionAndDomain("connection-id", "PROD")).thenReturn(row);

            PermissionProofFact fact = service.currentProof(
                    "connection-id", "PROD", PROVED_AT.plusSeconds(3600));

            assertEquals("PROVEN_READ_WRITE", fact.getProofStatus());
            assertNull(fact.getPrincipal());
        }

        @Test
        void currentProofRestoresPrincipalFromRow() {
            InfraConnectionPermissionProof row = new InfraConnectionPermissionProof();
            row.setProofStatus("PROVEN_OBSERVE_ONLY");
            row.setEvidenceCodes("SELECT_ALLOWED,WRITE_DENIED");
            row.setPrincipal("ops_readonly");
            row.setProvedAt(toLocal(PROVED_AT));
            row.setExpiresAt(toLocal(PROVED_AT.plus(PROOF_TTL)));
            when(mapper.selectByConnectionAndDomain("connection-id", "PROD")).thenReturn(row);

            PermissionProofFact fact = service.currentProof(
                    "connection-id", "PROD", "ops_readonly", PROVED_AT.plusSeconds(3600));

            assertEquals("ops_readonly", fact.getPrincipal());
        }
    }

}

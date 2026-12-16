package io.github.dengmeiluan.infra.security;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import org.junit.jupiter.api.Test;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * CredentialVerifierTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see ReadOnlyCredentialVerifierTest
 * @see AliyunCredentialDomainTest
 */
@Suite
@SelectClasses({CredentialVerifierTests.ReadOnlyCredentialVerifierTest.class, CredentialVerifierTests.AliyunCredentialDomainTest.class})
public final class CredentialVerifierTests {
    private CredentialVerifierTests() {
    }

    // ──── ReadOnlyCredentialVerifierTest ────

    static class ReadOnlyCredentialVerifierTest {

        @Test
        void mysqlAllowsOnlyReviewedReadPrivileges() throws Exception {
            InfrastructureMySqlReadOnlyCredentialVerifier verifier = new InfrastructureMySqlReadOnlyCredentialVerifier();

            assertTrue(verifier.supports(InfrastructureProductType.MYSQL));
            assertTrue(verifier.supports(InfrastructureProductType.POLARDB_MYSQL));
            assertFalse(verifier.supports(InfrastructureProductType.POSTGRESQL));
            assertDoesNotThrow(() -> verifier.verify(mysqlConnection(
                    "GRANT USAGE ON *.* TO `reader`@`%`",
                    "GRANT SELECT, SHOW VIEW ON `demo`.* TO `reader`@`%`")));
        }

        @Test
        void mysqlRejectsWriteUnknownGrantOptionAndMissingRows() throws Exception {
            InfrastructureMySqlReadOnlyCredentialVerifier verifier = new InfrastructureMySqlReadOnlyCredentialVerifier();

            assertThrows(BizException.class, () -> verifier.verify(mysqlConnection(
                    "GRANT SELECT, UPDATE ON `demo`.* TO `reader`@`%`")));
            assertThrows(BizException.class, () -> verifier.verify(mysqlConnection(
                    "GRANT ALL PRIVILEGES ON *.* TO `admin`@`%` WITH GRANT OPTION")));
            // 2.0.40:纯未知词(连 SELECT 都没证到)仍拒绝——fail closed 语义由
            // readSeen 缺失兜底(与 InfrastructureSqlCatalogPermissionProofEvaluatorTest 的补充测试同语义)
            assertThrows(BizException.class, () -> verifier.verify(mysqlConnection(
                    "GRANT EXECUTE ON PROCEDURE `demo`.`p` TO `reader`@`%`")));
            assertThrows(BizException.class, () -> verifier.verify(mysqlConnection()));
            assertThrows(BizException.class, () -> verifier.verify(mysqlConnection(
                    "GRANT SELECT ON `demo`.* TO `reader`@`%` WITH\t\tGRANT   OPTION")));
            assertThrows(BizException.class, () -> verifier.verify(mysqlConnection(
                    "GRANT SELECT, ON `demo`.* TO `reader`@`%`")));
        }

        @Test
        void mysqlSetsJdbcReadOnlyButDoesNotTreatItAsAuthorization() throws Exception {
            Connection connection = mysqlConnection();

            assertThrows(BizException.class,
                    () -> new InfrastructureMySqlReadOnlyCredentialVerifier().verify(connection));
            verify(connection).setReadOnly(true);
        }

        @Test
        void postgresqlAllowsOnlyUnprivilegedSelectRole() throws Exception {
            InfrastructurePostgreSqlReadOnlyCredentialVerifier verifier = new InfrastructurePostgreSqlReadOnlyCredentialVerifier();
            Connection connection = postgresConnection(false, new String[]{"SELECT"}, false, false);

            assertTrue(verifier.supports(InfrastructureProductType.POSTGRESQL));
            assertTrue(verifier.supports(InfrastructureProductType.POLARDB_POSTGRESQL));
            assertFalse(verifier.supports(InfrastructureProductType.MYSQL));
            assertDoesNotThrow(() -> verifier.verify(connection));
            verify(connection).setReadOnly(true);
        }

        @Test
        void postgresqlRejectsElevatedRoleFlags() throws Exception {
            for (int flag = 1; flag <= 5; flag++) {
                final int currentFlag = flag;
                assertThrows(BizException.class, () ->
                        new InfrastructurePostgreSqlReadOnlyCredentialVerifier().verify(
                                postgresConnectionWithRoleFlag(currentFlag)));
            }
        }

        @Test
        void postgresqlRejectsWriteTableDatabaseAndSchemaPrivileges() throws Exception {
            InfrastructurePostgreSqlReadOnlyCredentialVerifier verifier = new InfrastructurePostgreSqlReadOnlyCredentialVerifier();

            assertThrows(BizException.class, () -> verifier.verify(
                    postgresConnection(false, new String[]{"SELECT", "UPDATE"}, false, false)));
            assertThrows(BizException.class, () -> verifier.verify(
                    postgresConnection(false, new String[]{"SELECT"}, true, false)));
            assertThrows(BizException.class, () -> verifier.verify(
                    postgresConnection(false, new String[]{"SELECT"}, false, true)));
        }

        /**
         * 301 批新语义分档（旧契约锁的是「USAGE→写/ambiguous、routine/继承角色
         * 任意行→拒绝」的旧评估器行为，已按定案新语义重写）：
         * 列级写（UPDATE/INSERT）与序列 UPDATE 判写拒绝（红线不许松动）；
         * 序列 USAGE、routine EXECUTE（含 PUBLIC 默认 ACL）、无升权旗标且无表级
         * 写授权的继承角色不再产生任何证据，只读账号放行；继承角色带升权旗标
         * 或角色表级写授权仍拒绝。
         */
        @Test
        void postgresqlRejectsColumnSequenceRoutineAndInheritedRolePrivileges() throws Exception {
            InfrastructurePostgreSqlReadOnlyCredentialVerifier verifier = new InfrastructurePostgreSqlReadOnlyCredentialVerifier();

            // 列级写仍判写（红线）
            assertThrows(BizException.class, () -> verifier.verify(
                    postgresWithRows(InfrastructurePostgreSqlReadOnlyCredentialVerifier.COLUMN_PRIVILEGES_SQL,
                            new String[]{"UPDATE"})));
            assertThrows(BizException.class, () -> verifier.verify(
                    postgresWithRows(InfrastructurePostgreSqlReadOnlyCredentialVerifier.COLUMN_PRIVILEGES_SQL,
                            new String[]{"INSERT"})));
            // 序列 UPDATE（setval 改序号）判写
            assertThrows(BizException.class, () -> verifier.verify(
                    postgresWithRows(InfrastructurePostgreSqlReadOnlyCredentialVerifier.SEQUENCE_PRIVILEGES_SQL,
                            new String[]{"UPDATE"})));

            // 序列 USAGE / routine EXECUTE → 无任何证据，放行
            assertDoesNotThrow(() -> verifier.verify(
                    postgresWithRows(InfrastructurePostgreSqlReadOnlyCredentialVerifier.SEQUENCE_PRIVILEGES_SQL,
                            new String[]{"USAGE"})));
            assertDoesNotThrow(() -> verifier.verify(
                    postgresWithRows(InfrastructurePostgreSqlReadOnlyCredentialVerifier.ROUTINE_PRIVILEGES_SQL,
                            new String[]{"EXECUTE", "EXECUTE"})));

            // 继承角色：无旗标且无表级写授权 → 忽略不计，放行
            assertDoesNotThrow(() -> verifier.verify(
                    postgresWithMembership("app_reader", false, false)));
            // 继承角色：升权旗标 / 角色表级写授权 → 拒绝
            assertThrows(BizException.class, () -> verifier.verify(
                    postgresWithMembership("app_admin", true, false)));
            assertThrows(BizException.class, () -> verifier.verify(
                    postgresWithMembership("app_writer", false, true)));
        }

        @Test
        void postgresqlEnumeratesSequenceAclFromPgCatalog() throws Exception {
            assertTrue(InfrastructurePostgreSqlReadOnlyCredentialVerifier.SEQUENCE_PRIVILEGES_SQL
                    .contains("pg_catalog.pg_class"));
            assertTrue(InfrastructurePostgreSqlReadOnlyCredentialVerifier.SEQUENCE_PRIVILEGES_SQL
                    .contains("aclexplode"));
            assertTrue(InfrastructurePostgreSqlReadOnlyCredentialVerifier.SEQUENCE_PRIVILEGES_SQL
                    .contains("acldefault('s'"));
            assertFalse(InfrastructurePostgreSqlReadOnlyCredentialVerifier.SEQUENCE_PRIVILEGES_SQL
                    .contains("acldefault('S'"));
            assertFalse(InfrastructurePostgreSqlReadOnlyCredentialVerifier.SEQUENCE_PRIVILEGES_SQL
                    .contains("information_schema.usage_privileges"));

            InfrastructurePostgreSqlReadOnlyCredentialVerifier verifier = new InfrastructurePostgreSqlReadOnlyCredentialVerifier();
            // 301 批：序列 USAGE（连同 SELECT）只支撑 nextval/currval 序号读取一致性
            // ——pg_dump 只读配方 GRANT USAGE,SELECT ON ALL SEQUENCES 是只读，放行；
            // 序列 UPDATE 维持判写拒绝。
            assertDoesNotThrow(() -> verifier.verify(
                    postgresWithRows(InfrastructurePostgreSqlReadOnlyCredentialVerifier.SEQUENCE_PRIVILEGES_SQL,
                            new String[]{"USAGE"})));
            assertThrows(BizException.class, () -> verifier.verify(
                    postgresWithRows(InfrastructurePostgreSqlReadOnlyCredentialVerifier.SEQUENCE_PRIVILEGES_SQL,
                            new String[]{"UPDATE"})));

            assertDoesNotThrow(() -> verifier.verify(
                    postgresWithRows(InfrastructurePostgreSqlReadOnlyCredentialVerifier.SEQUENCE_PRIVILEGES_SQL,
                            new String[]{"SELECT"})));
        }

        @Test
        void postgresqlNullBooleanResultsFailClosed() throws Exception {
            InfrastructurePostgreSqlReadOnlyCredentialVerifier verifier = new InfrastructurePostgreSqlReadOnlyCredentialVerifier();

            Connection roleConnection = postgresConnection(false, new String[]{"SELECT"}, false, false);
            ResultSet role = singleBooleanRow(false, false, false, false, false);
            when(role.wasNull()).thenReturn(true);
            Statement roleStatement = roleConnection.createStatement();
            when(roleStatement.executeQuery(InfrastructurePostgreSqlReadOnlyCredentialVerifier.ROLE_FLAGS_SQL)).thenReturn(role);
            assertThrows(BizException.class, () -> verifier.verify(roleConnection));

            Connection databaseConnection = postgresConnection(false, new String[]{"SELECT"}, false, false);
            ResultSet database = singleBooleanRow(false, false);
            when(database.wasNull()).thenReturn(true);
            Statement databaseStatement = databaseConnection.createStatement();
            when(databaseStatement.executeQuery(InfrastructurePostgreSqlReadOnlyCredentialVerifier.DATABASE_PRIVILEGES_SQL))
                    .thenReturn(database);
            assertThrows(BizException.class, () -> verifier.verify(databaseConnection));

            Connection schemaConnection = postgresConnection(false, new String[]{"SELECT"}, false, false);
            ResultSet schema = singleBooleanRow(false);
            when(schema.wasNull()).thenReturn(true);
            Statement schemaStatement = schemaConnection.createStatement();
            when(schemaStatement.executeQuery(InfrastructurePostgreSqlReadOnlyCredentialVerifier.SCHEMA_PRIVILEGES_SQL))
                    .thenReturn(schema);
            assertThrows(BizException.class, () -> verifier.verify(schemaConnection));
        }

        @Test
        void verifiersFailClosedOnJdbcErrors() throws Exception {
            Connection connection = mock(Connection.class);
            when(connection.createStatement()).thenThrow(new SQLException("synthetic failure"));

            assertThrows(BizException.class,
                    () -> new InfrastructureMySqlReadOnlyCredentialVerifier().verify(connection));
            assertThrows(BizException.class,
                    () -> new InfrastructurePostgreSqlReadOnlyCredentialVerifier().verify(connection));
        }

        private static Connection mysqlConnection(String... grants) throws Exception {
            Connection connection = mock(Connection.class);
            Statement statement = mock(Statement.class);
            ResultSet resultSet = mock(ResultSet.class);
            when(connection.createStatement()).thenReturn(statement);
            when(statement.executeQuery(anyString())).thenReturn(resultSet);
            when(resultSet.next()).thenAnswer(invocation -> MysqlRows.next(grants));
            when(resultSet.getString(1)).thenAnswer(invocation -> MysqlRows.current(grants));
            MysqlRows.reset();
            return connection;
        }

        private static Connection postgresConnectionWithRoleFlag(int flag) throws Exception {
            Connection connection = postgresConnection(false, new String[]{"SELECT"}, false, false);
            Statement statement = connection.createStatement();
            ResultSet role = mock(ResultSet.class);
            when(role.next()).thenReturn(true, false);
            for (int index = 1; index <= 5; index++) {
                when(role.getBoolean(index)).thenReturn(index == flag);
            }
            when(statement.executeQuery(InfrastructurePostgreSqlReadOnlyCredentialVerifier.ROLE_FLAGS_SQL))
                    .thenReturn(role);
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
            when(statement.executeQuery(InfrastructurePostgreSqlReadOnlyCredentialVerifier.ROLE_FLAGS_SQL)).thenReturn(role);
            when(statement.executeQuery(InfrastructurePostgreSqlReadOnlyCredentialVerifier.TABLE_PRIVILEGES_SQL)).thenReturn(tables);
            when(statement.executeQuery(InfrastructurePostgreSqlReadOnlyCredentialVerifier.DATABASE_PRIVILEGES_SQL)).thenReturn(database);
            when(statement.executeQuery(InfrastructurePostgreSqlReadOnlyCredentialVerifier.SCHEMA_PRIVILEGES_SQL)).thenReturn(schemas);
            when(statement.executeQuery(InfrastructurePostgreSqlReadOnlyCredentialVerifier.COLUMN_PRIVILEGES_SQL)).thenReturn(columns);
            when(statement.executeQuery(InfrastructurePostgreSqlReadOnlyCredentialVerifier.SEQUENCE_PRIVILEGES_SQL)).thenReturn(sequences);
            when(statement.executeQuery(InfrastructurePostgreSqlReadOnlyCredentialVerifier.ROUTINE_PRIVILEGES_SQL)).thenReturn(routines);
            when(statement.executeQuery(InfrastructurePostgreSqlReadOnlyCredentialVerifier.ROLE_MEMBERSHIP_SQL)).thenReturn(memberships);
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

        /** 在标准只读连接上覆盖单条目录查询的返回行。 */
        private static Connection postgresWithRows(String sql, String[] values) throws Exception {
            Connection connection = postgresConnection(false, new String[]{"SELECT"}, false, false);
            Statement statement = connection.createStatement();
            // 先完成行集的嵌套 stub 再打桩 executeQuery，避免 UnfinishedStubbing
            ResultSet rows = stringRows(values);
            when(statement.executeQuery(sql)).thenReturn(rows);
            return connection;
        }

        /**
         * 301 批：角色成员资格查询新行形态——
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

        /** 在标准只读连接上覆盖角色成员资格查询的返回行。 */
        private static Connection postgresWithMembership(String roleName, boolean elevatedFlags,
                                                         boolean tableWrite) throws Exception {
            Connection connection = postgresConnection(false, new String[]{"SELECT"}, false, false);
            Statement statement = connection.createStatement();
            // 先完成行集的嵌套 stub 再打桩 executeQuery，避免 UnfinishedStubbing
            ResultSet rows = membershipRows(roleName, elevatedFlags, tableWrite);
            when(statement.executeQuery(InfrastructurePostgreSqlReadOnlyCredentialVerifier.ROLE_MEMBERSHIP_SQL))
                    .thenReturn(rows);
            return connection;
        }

        private static final class MysqlRows {
            private static int index;

            private static void reset() {
                index = -1;
            }

            private static boolean next(String[] values) {
                return ++index < values.length;
            }

            private static String current(String[] values) {
                return values[index];
            }
        }
    }


    // ──── AliyunCredentialDomainTest ────

    static class AliyunCredentialDomainTest {

        @Test
        void mapsOnlyCanonicalBusinessEnvironmentsToFixedDomains() {
            assertEquals(AliyunCredentialDomain.TEST,
                    AliyunCredentialDomain.forEnvironment("dev"));
            assertEquals(AliyunCredentialDomain.TEST,
                    AliyunCredentialDomain.forEnvironment("qa"));
            assertEquals(AliyunCredentialDomain.TEST,
                    AliyunCredentialDomain.forEnvironment("uat"));
            assertEquals(AliyunCredentialDomain.PROD,
                    AliyunCredentialDomain.forEnvironment("prod"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"", " ", "DEV", "production", "prod "})
        void rejectsEveryNonCanonicalEnvironment(String environment) {
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> AliyunCredentialDomain.forEnvironment(environment));

            assertEquals(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID,
                    exception.getErrorCode());
        }

        @Test
        void rejectsNullEnvironment() {
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> AliyunCredentialDomain.forEnvironment(null));

            assertEquals(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID,
                    exception.getErrorCode());
        }
    }

}

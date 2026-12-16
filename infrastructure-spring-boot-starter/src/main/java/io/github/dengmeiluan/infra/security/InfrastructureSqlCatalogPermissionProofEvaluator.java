package io.github.dengmeiluan.infra.security;

import io.github.dengmeiluan.infra.core.ConnectionVerificationContext;
import io.github.dengmeiluan.infra.model.PermissionProofFact;
import io.github.dengmeiluan.infra.registry.InfrastructureProductDescriptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * SQL-catalog permission-proof evaluator (SAFE-01..03, SAFE-08, SAFE-09).
 * Reads only grant metadata — MySQL {@code SHOW GRANTS} and PostgreSQL
 * {@code pg_catalog}/{@code information_schema} SELECTs — over a short-lived
 * connection supplied by the caller. It never writes, and any ambiguous or
 * failed evidence fails closed to an UNPROVEN fact. The two read-only
 * credential verifiers delegate to the same evidence core so the grant
 * interpretation cannot drift apart.
 */
@Component
public class InfrastructureSqlCatalogPermissionProofEvaluator implements PermissionProofEvaluator {

    public static final String SQL_CATALOG_PROOF_KIND = "SQL_CATALOG";

    public static final String SHOW_GRANTS_SQL = "SHOW GRANTS";
    public static final String ROLE_FLAGS_SQL =
            "SELECT rolsuper, rolcreatedb, rolcreaterole, rolreplication, rolbypassrls "
                    + "FROM pg_catalog.pg_roles WHERE rolname = CURRENT_USER";
    public static final String TABLE_PRIVILEGES_SQL =
            "SELECT privilege_type FROM information_schema.table_privileges";
    public static final String DATABASE_PRIVILEGES_SQL =
            "SELECT has_database_privilege(current_database(), 'CREATE'), "
                    + "has_database_privilege(current_database(), 'TEMP')";
    public static final String SCHEMA_PRIVILEGES_SQL =
            "SELECT has_schema_privilege(schema_name, 'CREATE') "
                    + "FROM information_schema.schemata";
    public static final String COLUMN_PRIVILEGES_SQL =
            "SELECT privilege_type FROM information_schema.column_privileges "
                    + "WHERE grantee IN (CURRENT_USER, 'PUBLIC')";
    public static final String SEQUENCE_PRIVILEGES_SQL =
            "SELECT acl.privilege_type FROM pg_catalog.pg_class sequence "
                    + "JOIN pg_catalog.pg_namespace namespace ON namespace.oid = sequence.relnamespace "
                    + "CROSS JOIN LATERAL aclexplode(COALESCE(sequence.relacl, "
                    + "acldefault('s', sequence.relowner))) acl "
                    + "WHERE sequence.relkind = 'S' "
                    + "AND namespace.nspname NOT IN ('pg_catalog','information_schema') "
                    + "AND (acl.grantee = 0 OR acl.grantee = "
                    + "(SELECT oid FROM pg_catalog.pg_roles WHERE rolname = CURRENT_USER))";
    public static final String ROUTINE_PRIVILEGES_SQL =
            "SELECT privilege_type FROM information_schema.routine_privileges "
                    + "WHERE routine_schema NOT IN ('pg_catalog','information_schema') "
                    + "AND grantee IN (CURRENT_USER, 'PUBLIC')";
    /**
     * 301 批收窄：角色成员资格不再一刀切判 admin。一层解析被授予角色（member →
     * granted role），连同其升权旗标与该角色的表级写权限存在性一并返回——
     * 旗标任一为真 → adminSeen；表级写权限 → writeSeen；仅有读/无证据 → 忽略。
     * 写集与 POSTGRES_TABLE_WRITE_PRIVILEGES 常量保持一致，改动须同步。
     */
    public static final String ROLE_MEMBERSHIP_SQL =
            "SELECT granted.rolname, granted.rolsuper, granted.rolcreatedb, "
                    + "granted.rolcreaterole, granted.rolreplication, granted.rolbypassrls, "
                    + "EXISTS (SELECT 1 FROM information_schema.role_table_grants role_grants "
                    + "WHERE role_grants.grantee = granted.rolname "
                    + "AND role_grants.privilege_type IN "
                    + "('INSERT','UPDATE','DELETE','TRUNCATE','REFERENCES','TRIGGER')) "
                    + "FROM pg_catalog.pg_auth_members membership "
                    + "JOIN pg_catalog.pg_roles member ON member.oid = membership.member "
                    + "JOIN pg_catalog.pg_roles granted ON granted.oid = membership.role "
                    + "WHERE member.rolname = CURRENT_USER";

    public static final String EVIDENCE_SELECT_ALLOWED = "SELECT_ALLOWED";
    public static final String EVIDENCE_WRITE_DENIED = "WRITE_DENIED";
    public static final String EVIDENCE_WRITE_ALLOWED = "WRITE_ALLOWED";
    public static final String EVIDENCE_ADMIN_GRANT_PRESENT = "ADMIN_GRANT_PRESENT";
    public static final String REASON_GRANT_EVIDENCE_AMBIGUOUS = "GRANT_EVIDENCE_AMBIGUOUS";
    public static final String REASON_PROOF_QUERY_FAILED = "PROOF_QUERY_FAILED";
    public static final String REASON_PROOF_DIALECT_UNSUPPORTED = "PROOF_DIALECT_UNSUPPORTED";

    private static final Set<String> MYSQL_DIALECT_KEYS = unmodifiable(
            "MYSQL", "POLARDB_MYSQL");
    private static final Set<String> POSTGRES_DIALECT_KEYS = unmodifiable(
            "POSTGRESQL", "POLARDB_POSTGRESQL");
    private static final Set<String> MYSQL_READ_PRIVILEGES = unmodifiable(
            "USAGE", "SELECT", "SHOW VIEW");
    // 2.0.40 误报修复(用户实证 ops_readonly 纯只读被误判 PROVEN_READ_WRITE):
    // LOCK TABLES 是一致性读运维权限(mysqldump 只读账号标配),不是数据写;
    // PROCESS 只是查看进程列表、REPLICATION SLAVE/CLIENT 只是拉 binlog——
    // 均从危险集移出。真正的数据写(INSERT/UPDATE/DELETE/CREATE/ALTER/DROP...)
    // 与实例级管理(SUPER/FILE/SHUTDOWN/RELOAD/GRANT OPTION/CREATE USER)仍在集内。
    private static final Set<String> MYSQL_WRITE_PRIVILEGES = unmodifiable(
            "INSERT", "UPDATE", "DELETE", "ALL", "ALL PRIVILEGES", "CREATE", "DROP",
            "ALTER", "INDEX", "REFERENCES", "TRIGGER", "EVENT", "CREATE VIEW",
            "CREATE ROUTINE", "ALTER ROUTINE", "CREATE TEMPORARY TABLES");
    private static final Set<String> MYSQL_ADMIN_PRIVILEGES = unmodifiable(
            "SUPER", "GRANT OPTION", "RELOAD", "SHUTDOWN", "FILE",
            "CREATE USER");
    private static final Set<String> POSTGRES_TABLE_WRITE_PRIVILEGES = unmodifiable(
            "INSERT", "UPDATE", "DELETE", "TRUNCATE", "REFERENCES", "TRIGGER");

    private final Duration proofTtl;

    @Autowired
    public InfrastructureSqlCatalogPermissionProofEvaluator(
            @Value("${infrastructure.proof-ttl-hours:24}") long proofTtlHours) {
        this(Duration.ofHours(proofTtlHours));
    }

    public InfrastructureSqlCatalogPermissionProofEvaluator(Duration proofTtl) {
        this.proofTtl = Objects.requireNonNull(proofTtl, "Proof TTL is required");
    }

    @Override
    public boolean supports(InfrastructureProductDescriptor descriptor) {
        return descriptor != null
                && SQL_CATALOG_PROOF_KIND.equals(descriptor.getPermissionProofKind());
    }

    @Override
    public PermissionProofFact evaluate(InfrastructureProductDescriptor descriptor,
                                        Connection connection,
                                        ConnectionVerificationContext context) {
        String productKey = descriptor == null ? null : descriptor.getProductKey();
        boolean mysqlDialect = productKey != null && MYSQL_DIALECT_KEYS.contains(productKey);
        boolean postgresDialect = productKey != null && POSTGRES_DIALECT_KEYS.contains(productKey);
        if (!mysqlDialect && !postgresDialect) {
            return PermissionProofFact.unproven(REASON_PROOF_DIALECT_UNSUPPORTED);
        }
        if (connection == null) {
            return PermissionProofFact.unproven(REASON_PROOF_QUERY_FAILED);
        }
        CatalogEvidence evidence;
        try {
            evidence = mysqlDialect
                    ? readMySqlCatalogEvidence(connection)
                    : readPostgresCatalogEvidence(connection);
        } catch (SQLException exception) {
            return PermissionProofFact.unproven(REASON_PROOF_QUERY_FAILED);
        } catch (RuntimeException exception) {
            return PermissionProofFact.unproven(REASON_PROOF_QUERY_FAILED);
        }
        return toFact(evidence, context);
    }

    private PermissionProofFact toFact(CatalogEvidence evidence,
                                       ConnectionVerificationContext context) {
        Clock clock = context == null ? Clock.systemUTC() : context.getClock();
        Instant provedAt = clock.instant();
        Instant expiresAt = provedAt.plus(proofTtl);
        if (evidence.adminSeen) {
            return PermissionProofFact.provenReadWrite(evidence.writeSeen
                            ? Arrays.asList(EVIDENCE_ADMIN_GRANT_PRESENT, EVIDENCE_WRITE_ALLOWED)
                            : Collections.singletonList(EVIDENCE_ADMIN_GRANT_PRESENT),
                    provedAt, expiresAt);
        }
        if (evidence.writeSeen) {
            return PermissionProofFact.provenReadWrite(
                    Collections.singletonList(EVIDENCE_WRITE_ALLOWED), provedAt, expiresAt);
        }
        if (evidence.ambiguous || !evidence.readSeen) {
            return PermissionProofFact.unproven(REASON_GRANT_EVIDENCE_AMBIGUOUS);
        }
        return PermissionProofFact.provenObserveOnly(
                Arrays.asList(EVIDENCE_SELECT_ALLOWED, EVIDENCE_WRITE_DENIED),
                provedAt, expiresAt);
    }

    static CatalogEvidence readMySqlCatalogEvidence(Connection connection) throws SQLException {
        CatalogEvidence evidence = new CatalogEvidence();
        connection.setReadOnly(true);
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(SHOW_GRANTS_SQL)) {
            boolean found = false;
            while (rows.next()) {
                found = true;
                classifyMySqlGrant(rows.getString(1), evidence);
            }
            if (!found) {
                evidence.ambiguous = true;
            }
        }
        return evidence;
    }

    private static void classifyMySqlGrant(String grant, CatalogEvidence evidence) {
        if (grant == null) {
            evidence.ambiguous = true;
            return;
        }
        String normalized = grant.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
        if (!normalized.startsWith("GRANT ")) {
            evidence.ambiguous = true;
            return;
        }
        if (normalized.contains("WITH GRANT OPTION")) {
            evidence.adminSeen = true;
        }
        int onIndex = normalized.indexOf(" ON ");
        if (onIndex <= "GRANT ".length()
                || normalized.substring(onIndex + 4).trim().isEmpty()) {
            evidence.ambiguous = true;
            return;
        }
        String privilegeText = normalized.substring("GRANT ".length(), onIndex).trim();
        if (privilegeText.isEmpty()) {
            evidence.ambiguous = true;
            return;
        }
        // 301 批：列级权限形如 "SELECT (id), INSERT (name, addr)"——列清单内
        // 可能含逗号，先折叠括号段再按逗号分割，避免把 "INSERT (name" 拆成
        // 未知 token 漏判（表级 SELECT + 列级 INSERT 曾被误判只读交付）。
        String tokenText = privilegeText.replaceAll("\\([^)]*\\)", "(COLS)");
        for (String token : tokenText.split(",", -1)) {
            String value = token.trim().replaceAll("\\s+", " ");
            int columnListIndex = value.indexOf("(COLS)");
            if (columnListIndex >= 0) {
                // 列级授权：剥掉列清单，按基础权限词分类（写词→写、读词→读）
                value = value.substring(0, columnListIndex).trim();
            }
            if (MYSQL_READ_PRIVILEGES.contains(value)) {
                evidence.readSeen = true;
            } else if (MYSQL_WRITE_PRIVILEGES.contains(value)) {
                evidence.writeSeen = true;
            } else if (MYSQL_ADMIN_PRIVILEGES.contains(value)) {
                evidence.adminSeen = true;
            } else if (value.isEmpty()) {
                // 空权限 token(如 "GRANT SELECT, ON ...")是畸形授权,维持 ambiguous 拒绝
                evidence.ambiguous = true;
            }
            // 2.0.40:未知权限词(如 XA_RECOVER_ADMIN/动态权限)不判 ambiguous——只读账号
            // 常带大量未枚举的运维/动态权限,整体 UNPROVEN 会把它推进验证解锁循环;
            // 判定只依据已识别的写/admin 权限(fail closed 语义保持:没证据就不放行写)。
        }
    }

    static CatalogEvidence readPostgresCatalogEvidence(Connection connection) throws SQLException {
        CatalogEvidence evidence = new CatalogEvidence();
        connection.setReadOnly(true);
        try (Statement statement = connection.createStatement()) {
            readPostgresRoleFlags(statement, evidence);
            readPostgresTablePrivileges(statement, evidence);
            readPostgresSelectOnly(statement, COLUMN_PRIVILEGES_SQL, evidence);
            readPostgresSequencePrivileges(statement, evidence);
            readPostgresRoutinePrivileges(statement);
            readPostgresMemberships(statement, evidence);
            readPostgresDatabasePrivileges(statement, evidence);
            readPostgresSchemaPrivileges(statement, evidence);
        }
        return evidence;
    }

    private static void readPostgresRoleFlags(Statement statement, CatalogEvidence evidence)
            throws SQLException {
        try (ResultSet rows = statement.executeQuery(ROLE_FLAGS_SQL)) {
            if (!rows.next()) {
                evidence.ambiguous = true;
                return;
            }
            for (int index = 1; index <= 5; index++) {
                if (readBoolean(rows, index, evidence)) {
                    evidence.adminSeen = true;
                }
            }
            if (rows.next()) {
                evidence.ambiguous = true;
            }
        }
    }

    private static void readPostgresTablePrivileges(Statement statement, CatalogEvidence evidence)
            throws SQLException {
        try (ResultSet rows = statement.executeQuery(TABLE_PRIVILEGES_SQL)) {
            boolean found = false;
            while (rows.next()) {
                found = true;
                String privilege = normalizePrivilege(rows.getString(1));
                if ("SELECT".equals(privilege)) {
                    evidence.readSeen = true;
                } else if (privilege != null
                        && POSTGRES_TABLE_WRITE_PRIVILEGES.contains(privilege)) {
                    evidence.writeSeen = true;
                } else {
                    evidence.ambiguous = true;
                }
            }
            if (!found) {
                evidence.ambiguous = true;
            }
        }
    }

    private static void readPostgresSelectOnly(Statement statement, String sql,
                                               CatalogEvidence evidence) throws SQLException {
        try (ResultSet rows = statement.executeQuery(sql)) {
            while (rows.next()) {
                String privilege = normalizePrivilege(rows.getString(1));
                if ("SELECT".equals(privilege)) {
                    continue;
                }
                if (privilege != null && POSTGRES_TABLE_WRITE_PRIVILEGES.contains(privilege)) {
                    evidence.writeSeen = true;
                } else {
                    evidence.ambiguous = true;
                }
            }
        }
    }

    private static void readPostgresSequencePrivileges(Statement statement,
                                                       CatalogEvidence evidence)
            throws SQLException {
        try (ResultSet rows = statement.executeQuery(SEQUENCE_PRIVILEGES_SQL)) {
            while (rows.next()) {
                String privilege = normalizePrivilege(rows.getString(1));
                // 301 批：序列 USAGE（连同 SELECT）只支撑 nextval/currval 序号读取
                // ——pg_dump 只读配方 GRANT USAGE,SELECT ON ALL SEQUENCES 直接中招，
                // 不构成表数据写；序列 UPDATE（setval 改序号）维持判写。
                if ("SELECT".equals(privilege) || "USAGE".equals(privilege)) {
                    evidence.readSeen = true;
                } else if ("UPDATE".equals(privilege)) {
                    evidence.writeSeen = true;
                } else {
                    evidence.ambiguous = true;
                }
            }
        }
    }

    private static void readPostgresRoutinePrivileges(Statement statement)
            throws SQLException {
        // 301 批：routine_privileges 不再产生任何证据——PUBLIC EXECUTE 是 PG 默认
        // ACL，任何账号都有行，此前任意行即 ambiguous 把全部 PG 只读账号 fail
        // closed 卡死在 UNPROVEN。EXECUTE 只证明可调用函数，与表数据读/写无关：
        // 永不判写、永不 ambiguous、也不计为读证据。查询保留仅作目录可观测性。
        try (ResultSet rows = statement.executeQuery(ROUTINE_PRIVILEGES_SQL)) {
            while (rows.next()) {
                // 忽略：EXECUTE（含 PUBLIC 默认授予）不产生任何证据
            }
        }
    }

    private static void readPostgresMemberships(Statement statement, CatalogEvidence evidence)
            throws SQLException {
        // 301 批收窄：成员资格逐行评估，不再一刀切 admin——
        // 旗标（rolsuper/rolcreatedb/rolcreaterole/rolreplication/rolbypassrls）
        // 任一为真 → adminSeen；被授予角色持有表级写权限 → writeSeen；
        // 仅有读/无任何升权证据的成员资格 → 忽略（不 ambiguous 不 admin）。
        try (ResultSet rows = statement.executeQuery(ROLE_MEMBERSHIP_SQL)) {
            while (rows.next()) {
                if (rows.getString(1) == null) {
                    evidence.ambiguous = true;
                    continue;
                }
                boolean elevated = false;
                for (int index = 2; index <= 6; index++) {
                    if (readBoolean(rows, index, evidence)) {
                        elevated = true;
                    }
                }
                if (elevated) {
                    evidence.adminSeen = true;
                }
                // 第 7 列 EXISTS 恒非 NULL，直接读布尔
                if (rows.getBoolean(7)) {
                    evidence.writeSeen = true;
                }
            }
        }
    }

    private static void readPostgresDatabasePrivileges(Statement statement,
                                                       CatalogEvidence evidence)
            throws SQLException {
        try (ResultSet rows = statement.executeQuery(DATABASE_PRIVILEGES_SQL)) {
            if (!rows.next()) {
                evidence.ambiguous = true;
                return;
            }
            boolean create = readBoolean(rows, 1, evidence);
            boolean temporary = readBoolean(rows, 2, evidence);
            // 2.0.41 PG 误报修复(polarpg_price_conn 实证):TEMP 是 PG 默认授予 PUBLIC
            // 的会话级临时表权限——任何纯只读账号都有,判写等于 100% 误伤全部 PG 连接;
            // 移出写判定。CREATE(能在库内建 schema 对象)保留为写。
            if (create) {
                evidence.writeSeen = true;
            }
            if (temporary) {
                evidence.readSeen = true;
            }
            if (rows.next()) {
                evidence.ambiguous = true;
            }
        }
    }

    private static void readPostgresSchemaPrivileges(Statement statement,
                                                     CatalogEvidence evidence)
            throws SQLException {
        try (ResultSet rows = statement.executeQuery(SCHEMA_PRIVILEGES_SQL)) {
            boolean found = false;
            while (rows.next()) {
                found = true;
                if (readBoolean(rows, 1, evidence)) {
                    evidence.writeSeen = true;
                }
            }
            if (!found) {
                evidence.ambiguous = true;
            }
        }
    }

    private static boolean readBoolean(ResultSet rows, int index, CatalogEvidence evidence)
            throws SQLException {
        boolean value = rows.getBoolean(index);
        if (rows.wasNull()) {
            evidence.ambiguous = true;
            return false;
        }
        return value;
    }

    private static String normalizePrivilege(String privilege) {
        return privilege == null ? null
                : privilege.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }

    private static Set<String> unmodifiable(String... values) {
        return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(values)));
    }

    /**
     * Aggregated grant evidence flags; never carries raw grant text so nothing
     * sensitive can leak into facts or logs.
     */
    static final class CatalogEvidence {
        boolean readSeen;
        boolean writeSeen;
        boolean adminSeen;
        boolean ambiguous;

        boolean isObserveOnly() {
            return readSeen && !writeSeen && !adminSeen && !ambiguous;
        }
    }
}

package io.github.dengmeiluan.infra.security;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.SQLException;

@Component
public class PostgreSqlReadOnlyCredentialVerifier implements ReadOnlyCredentialVerifier {
    public static final String ROLE_FLAGS_SQL =
            SqlCatalogPermissionProofEvaluator.ROLE_FLAGS_SQL;
    public static final String TABLE_PRIVILEGES_SQL =
            SqlCatalogPermissionProofEvaluator.TABLE_PRIVILEGES_SQL;
    public static final String DATABASE_PRIVILEGES_SQL =
            SqlCatalogPermissionProofEvaluator.DATABASE_PRIVILEGES_SQL;
    public static final String SCHEMA_PRIVILEGES_SQL =
            SqlCatalogPermissionProofEvaluator.SCHEMA_PRIVILEGES_SQL;
    public static final String COLUMN_PRIVILEGES_SQL =
            SqlCatalogPermissionProofEvaluator.COLUMN_PRIVILEGES_SQL;
    public static final String SEQUENCE_PRIVILEGES_SQL =
            SqlCatalogPermissionProofEvaluator.SEQUENCE_PRIVILEGES_SQL;
    public static final String ROUTINE_PRIVILEGES_SQL =
            SqlCatalogPermissionProofEvaluator.ROUTINE_PRIVILEGES_SQL;
    public static final String ROLE_MEMBERSHIP_SQL =
            SqlCatalogPermissionProofEvaluator.ROLE_MEMBERSHIP_SQL;

    @Override
    public boolean supports(InfrastructureProductType productType) {
        return productType == InfrastructureProductType.POSTGRESQL
                || productType == InfrastructureProductType.POLARDB_POSTGRESQL;
    }

    @Override
    public void verify(Connection connection) throws SQLException {
        if (connection == null) {
            throw rejected();
        }
        try {
            SqlCatalogPermissionProofEvaluator.CatalogEvidence evidence =
                    SqlCatalogPermissionProofEvaluator.readPostgresCatalogEvidence(connection);
            if (!evidence.isObserveOnly()) {
                throw rejected();
            }
        } catch (BizException exception) {
            throw exception;
        } catch (SQLException exception) {
            throw rejected();
        } catch (RuntimeException exception) {
            throw rejected();
        }
    }

    private BizException rejected() {
        return new BizException("Read-only credential verification failed");
    }
}

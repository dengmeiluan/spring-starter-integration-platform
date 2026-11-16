package io.github.dengmeiluan.infra.security;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.SQLException;

@Component
public class InfrastructurePostgreSqlReadOnlyCredentialVerifier implements ReadOnlyCredentialVerifier {
    public static final String ROLE_FLAGS_SQL =
            InfrastructureSqlCatalogPermissionProofEvaluator.ROLE_FLAGS_SQL;
    public static final String TABLE_PRIVILEGES_SQL =
            InfrastructureSqlCatalogPermissionProofEvaluator.TABLE_PRIVILEGES_SQL;
    public static final String DATABASE_PRIVILEGES_SQL =
            InfrastructureSqlCatalogPermissionProofEvaluator.DATABASE_PRIVILEGES_SQL;
    public static final String SCHEMA_PRIVILEGES_SQL =
            InfrastructureSqlCatalogPermissionProofEvaluator.SCHEMA_PRIVILEGES_SQL;
    public static final String COLUMN_PRIVILEGES_SQL =
            InfrastructureSqlCatalogPermissionProofEvaluator.COLUMN_PRIVILEGES_SQL;
    public static final String SEQUENCE_PRIVILEGES_SQL =
            InfrastructureSqlCatalogPermissionProofEvaluator.SEQUENCE_PRIVILEGES_SQL;
    public static final String ROUTINE_PRIVILEGES_SQL =
            InfrastructureSqlCatalogPermissionProofEvaluator.ROUTINE_PRIVILEGES_SQL;
    public static final String ROLE_MEMBERSHIP_SQL =
            InfrastructureSqlCatalogPermissionProofEvaluator.ROLE_MEMBERSHIP_SQL;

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
            InfrastructureSqlCatalogPermissionProofEvaluator.CatalogEvidence evidence =
                    InfrastructureSqlCatalogPermissionProofEvaluator.readPostgresCatalogEvidence(connection);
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

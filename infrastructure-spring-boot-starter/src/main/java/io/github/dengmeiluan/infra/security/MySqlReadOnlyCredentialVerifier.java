package io.github.dengmeiluan.infra.security;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.SQLException;

@Component
public class MySqlReadOnlyCredentialVerifier implements ReadOnlyCredentialVerifier {
    public static final String SHOW_GRANTS_SQL =
            SqlCatalogPermissionProofEvaluator.SHOW_GRANTS_SQL;

    @Override
    public boolean supports(InfrastructureProductType productType) {
        return productType == InfrastructureProductType.MYSQL
                || productType == InfrastructureProductType.POLARDB_MYSQL;
    }

    @Override
    public void verify(Connection connection) throws SQLException {
        if (connection == null) {
            throw rejected();
        }
        try {
            SqlCatalogPermissionProofEvaluator.CatalogEvidence evidence =
                    SqlCatalogPermissionProofEvaluator.readMySqlCatalogEvidence(connection);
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

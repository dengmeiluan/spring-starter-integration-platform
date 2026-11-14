package io.github.dengmeiluan.infra.security;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;

import java.sql.Connection;
import java.sql.SQLException;

public interface ReadOnlyCredentialVerifier {
    boolean supports(InfrastructureProductType productType);

    void verify(Connection connection) throws SQLException;
}

package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;

import java.util.Set;

public interface InfrastructureConnectionVerifier {

    Set<String> supportedProductTypes();

    ConnectionVerificationResult verify(
            ResolvedInfrastructureConnection connection,
            ConnectionVerificationContext context);
}

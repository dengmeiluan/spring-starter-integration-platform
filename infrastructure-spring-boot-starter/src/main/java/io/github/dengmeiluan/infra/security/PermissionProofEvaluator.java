package io.github.dengmeiluan.infra.security;

import io.github.dengmeiluan.infra.core.ConnectionVerificationContext;
import io.github.dengmeiluan.infra.model.PermissionProofFact;
import io.github.dengmeiluan.infra.registry.InfrastructureProductDescriptor;

import java.sql.Connection;

/**
 * Observation-only permission-proof evaluator. Implementations may only read
 * catalog metadata over the supplied short-lived connection; they must never
 * write, consume, or acknowledge anything (SAFE-01..03). Ambiguous or failed
 * evidence must fail closed to an UNPROVEN fact (SAFE-08, SAFE-09).
 */
public interface PermissionProofEvaluator {

    boolean supports(InfrastructureProductDescriptor descriptor);

    PermissionProofFact evaluate(InfrastructureProductDescriptor descriptor,
                                 Connection connection,
                                 ConnectionVerificationContext context);
}

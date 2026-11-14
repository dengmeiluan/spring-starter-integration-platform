package io.github.dengmeiluan.infra.catalog;

/**
 * Persists validated infrastructure scan results and exact verification outcomes.
 */
public interface InfrastructureResourceCatalogService {

    void reconcile(InfrastructureSource source, InfrastructureScanBatch batch);

    void recordVerification(InfrastructureVerificationResult result);
}

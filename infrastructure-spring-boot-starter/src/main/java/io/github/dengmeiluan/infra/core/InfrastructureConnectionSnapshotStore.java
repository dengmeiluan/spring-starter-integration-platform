package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionSourceStatusVO;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Requirements: SNAP-02, SNAP-04, SNAP-05, SNAP-08, SNAP-09, SNAP-10, DB-03, DB-04.
 *
 * Durable fact source for the connection center. Publication is atomic and
 * never removes the previous published snapshot while a candidate is being
 * staged; loading rebuilds the L1 cache entry from published rows only.
 */
public interface InfrastructureConnectionSnapshotStore {

    Optional<InfrastructureConnectionSnapshotCache.CachedSnapshot> loadPublished(
            Instant l1ExpiresAt);

    void publish(InfrastructureConnectionListVO list,
                 Map<String, SourceLocator> locators,
                 Instant l1ExpiresAt);

    Optional<SourceLocator> findPublishedLocator(String connectionId);

    void updateSourceState(InfrastructureConnectionSourceStatusVO status);

    List<InfrastructureConnectionSourceStatusVO> loadSourceStates();

    void updateVerification(String connectionId, ConnectionVerificationResult result);

    /**
     * Convenience store for tests and legacy constructors: never restores,
     * never persists, and never fails.
     */
    static InfrastructureConnectionSnapshotStore noOp() {
        return new InfrastructureConnectionSnapshotStore() {
            @Override
            public Optional<InfrastructureConnectionSnapshotCache.CachedSnapshot> loadPublished(
                    Instant l1ExpiresAt) {
                return Optional.empty();
            }

            @Override
            public void publish(InfrastructureConnectionListVO list,
                                Map<String, SourceLocator> locators,
                                Instant l1ExpiresAt) {
            }

            @Override
            public Optional<SourceLocator> findPublishedLocator(String connectionId) {
                return Optional.empty();
            }

            @Override
            public void updateSourceState(InfrastructureConnectionSourceStatusVO status) {
            }

            @Override
            public List<InfrastructureConnectionSourceStatusVO> loadSourceStates() {
                return java.util.Collections.emptyList();
            }

            @Override
            public void updateVerification(String connectionId,
                                           ConnectionVerificationResult result) {
            }
        };
    }
}

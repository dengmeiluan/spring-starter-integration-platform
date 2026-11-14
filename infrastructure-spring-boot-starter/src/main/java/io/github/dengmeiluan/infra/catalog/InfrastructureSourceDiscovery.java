package io.github.dengmeiluan.infra.catalog;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Value
public class InfrastructureSourceDiscovery {
    InfrastructureScanStatus status;
    List<InfrastructureSource> sources;
    InfrastructureCatalogErrorCode errorCode;
    Instant attemptedAt;

    @Builder
    public InfrastructureSourceDiscovery(
            InfrastructureScanStatus status,
            List<InfrastructureSource> sources,
            InfrastructureCatalogErrorCode errorCode,
            Instant attemptedAt) {
        this.status = status;
        this.sources = sources == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(sources));
        this.errorCode = errorCode;
        this.attemptedAt = attemptedAt;
    }

    public static InfrastructureSourceDiscovery success(
            List<InfrastructureSource> sources, Instant attemptedAt) {
        return new InfrastructureSourceDiscovery(
                InfrastructureScanStatus.SUCCESS, sources, null, attemptedAt);
    }

    public static InfrastructureSourceDiscovery partial(
            List<InfrastructureSource> sources,
            InfrastructureCatalogErrorCode errorCode,
            Instant attemptedAt) {
        return new InfrastructureSourceDiscovery(
                InfrastructureScanStatus.PARTIAL, sources, errorCode, attemptedAt);
    }

    public static InfrastructureSourceDiscovery failed(
            InfrastructureCatalogErrorCode errorCode, Instant attemptedAt) {
        return new InfrastructureSourceDiscovery(
                InfrastructureScanStatus.FAILED, Collections.emptyList(), errorCode, attemptedAt);
    }
}

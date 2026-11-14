package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Value
public class InfrastructureExportPreflightVO {
    String status;
    String snapshotVersion;
    String selectionDigest;
    List<InfrastructureExportPreflightItemVO> items;
    Map<String, Integer> counts;
    boolean productionConfirmationRequired;
    String auditReceiptId;
    String confirmationToken;
    int inputReferenceCount;
    int candidateReferenceCount;
    int uniqueConnectionCount;
    int duplicateReferenceCount;
    int providerExcludedReferenceCount;
    int preferredProviderConnectionCount;
    int fallbackProviderConnectionCount;
    String preferredProvider;
    String providerSelectionMode;
    List<InfrastructureExportFormatRiskVO> formatRisks;

    public InfrastructureExportPreflightVO(
            String status,
            String snapshotVersion,
            String selectionDigest,
            List<InfrastructureExportPreflightItemVO> items,
            Map<String, Integer> counts,
            boolean productionConfirmationRequired,
            String auditReceiptId,
            String confirmationToken) {
        this(status, snapshotVersion, selectionDigest, items, counts,
                productionConfirmationRequired, auditReceiptId, confirmationToken,
                items == null ? 0 : items.size(), items == null ? 0 : items.size(),
                items == null ? 0 : items.size(), 0, 0, 0, 0,
                null, "PREFER_WITH_FALLBACK");
    }

    public InfrastructureExportPreflightVO(
            String status,
            String snapshotVersion,
            String selectionDigest,
            List<InfrastructureExportPreflightItemVO> items,
            Map<String, Integer> counts,
            boolean productionConfirmationRequired,
            String auditReceiptId,
            String confirmationToken,
            int inputReferenceCount,
            int uniqueConnectionCount,
            int duplicateReferenceCount,
            String preferredProvider) {
        this(status, snapshotVersion, selectionDigest, items, counts,
                productionConfirmationRequired, auditReceiptId, confirmationToken,
                inputReferenceCount, inputReferenceCount, uniqueConnectionCount,
                duplicateReferenceCount, 0, 0, 0, preferredProvider,
                "PREFER_WITH_FALLBACK");
    }

    public InfrastructureExportPreflightVO(
            String status,
            String snapshotVersion,
            String selectionDigest,
            List<InfrastructureExportPreflightItemVO> items,
            Map<String, Integer> counts,
            boolean productionConfirmationRequired,
            String auditReceiptId,
            String confirmationToken,
            int inputReferenceCount,
            int candidateReferenceCount,
            int uniqueConnectionCount,
            int duplicateReferenceCount,
            int providerExcludedReferenceCount,
            int preferredProviderConnectionCount,
            int fallbackProviderConnectionCount,
            String preferredProvider,
            String providerSelectionMode) {
        this(status, snapshotVersion, selectionDigest, items, counts,
                productionConfirmationRequired, auditReceiptId, confirmationToken,
                inputReferenceCount, candidateReferenceCount, uniqueConnectionCount,
                duplicateReferenceCount, providerExcludedReferenceCount,
                preferredProviderConnectionCount, fallbackProviderConnectionCount,
                preferredProvider, providerSelectionMode, null);
    }

    public InfrastructureExportPreflightVO(
            String status,
            String snapshotVersion,
            String selectionDigest,
            List<InfrastructureExportPreflightItemVO> items,
            Map<String, Integer> counts,
            boolean productionConfirmationRequired,
            String auditReceiptId,
            String confirmationToken,
            int inputReferenceCount,
            int candidateReferenceCount,
            int uniqueConnectionCount,
            int duplicateReferenceCount,
            int providerExcludedReferenceCount,
            int preferredProviderConnectionCount,
            int fallbackProviderConnectionCount,
            String preferredProvider,
            String providerSelectionMode,
            List<InfrastructureExportFormatRiskVO> formatRisks) {
        this.status = status;
        this.snapshotVersion = snapshotVersion;
        this.selectionDigest = selectionDigest;
        this.items = Collections.unmodifiableList(new ArrayList<>(
                items == null ? Collections.emptyList() : items));
        this.counts = Collections.unmodifiableMap(new LinkedHashMap<>(
                counts == null ? Collections.emptyMap() : counts));
        this.productionConfirmationRequired = productionConfirmationRequired;
        this.auditReceiptId = auditReceiptId;
        this.confirmationToken = confirmationToken;
        this.inputReferenceCount = inputReferenceCount;
        this.candidateReferenceCount = candidateReferenceCount;
        this.uniqueConnectionCount = uniqueConnectionCount;
        this.duplicateReferenceCount = duplicateReferenceCount;
        this.providerExcludedReferenceCount = providerExcludedReferenceCount;
        this.preferredProviderConnectionCount = preferredProviderConnectionCount;
        this.fallbackProviderConnectionCount = fallbackProviderConnectionCount;
        this.preferredProvider = preferredProvider;
        this.providerSelectionMode = providerSelectionMode;
        this.formatRisks = Collections.unmodifiableList(new ArrayList<>(
                formatRisks == null ? Collections.emptyList() : formatRisks));
    }
}

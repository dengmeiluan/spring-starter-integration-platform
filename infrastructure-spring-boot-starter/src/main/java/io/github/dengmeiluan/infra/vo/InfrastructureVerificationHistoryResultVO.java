package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Value
public class InfrastructureVerificationHistoryResultVO {
    List<InfrastructureConnectionVerificationHistoryVO> records;
    String status;
    String reasonCode;

    public InfrastructureVerificationHistoryResultVO(
            List<InfrastructureConnectionVerificationHistoryVO> records,
            String status,
            String reasonCode) {
        this.records = Collections.unmodifiableList(new ArrayList<>(
                records == null ? Collections.emptyList() : records));
        this.status = status;
        this.reasonCode = reasonCode;
    }

    public static InfrastructureVerificationHistoryResultVO available(
            List<InfrastructureConnectionVerificationHistoryVO> records) {
        return new InfrastructureVerificationHistoryResultVO(records, "AVAILABLE", null);
    }

    public static InfrastructureVerificationHistoryResultVO notConfigured() {
        return new InfrastructureVerificationHistoryResultVO(
                Collections.emptyList(), "NOT_CONFIGURED",
                "VERIFICATION_AUDIT_HMAC_NOT_CONFIGURED");
    }

    public static InfrastructureVerificationHistoryResultVO storageUnavailable() {
        return new InfrastructureVerificationHistoryResultVO(
                Collections.emptyList(), "STORAGE_UNAVAILABLE",
                "VERIFICATION_AUDIT_STORAGE_UNAVAILABLE");
    }

    public static InfrastructureVerificationHistoryResultVO disabled() {
        return new InfrastructureVerificationHistoryResultVO(
                Collections.emptyList(), "DISABLED", "VERIFICATION_AUDIT_DISABLED");
    }
}

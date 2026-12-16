package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;

final class InfrastructureConnectionVerificationEligibility {

    private InfrastructureConnectionVerificationEligibility() {
    }

    static boolean isEligible(InfrastructureConnectionVO record) {
        return record != null
                && !record.isStale()
                && "SUCCESS".equals(record.getParseStatus())
                && record.getAllowedActions().contains("VERIFY_CONNECTION");
    }
}

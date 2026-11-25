package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionInstanceQuery;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionRefreshProgress;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureVerificationHistoryResultVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;

import java.util.function.Consumer;

public interface InfrastructureConnectionService {
    InfrastructureConnectionListVO list(InfrastructureConnectionQuery query);

    /** 实例视图（2026-11-25）：同一份快照按 (productType, instanceId) 去重分组。 */
    InfrastructureConnectionInstanceListVO listInstances(InfrastructureConnectionInstanceQuery query);

    InfrastructureConnectionListVO refresh(InfrastructureConnectionQuery query);

    InfrastructureVerificationHistoryResultVO verificationHistory(String connectionId);

    default InfrastructureConnectionListVO refresh(
            InfrastructureConnectionQuery query,
            Consumer<InfrastructureConnectionRefreshProgress> progressObserver) {
        return refresh(query);
    }

    InfrastructureSecretVO reveal(String connectionId, String field);

    InfrastructureSecretVO copy(String connectionId, String format);
}

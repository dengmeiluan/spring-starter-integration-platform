package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionInstanceQuery;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionRefreshProgress;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureVerificationHistoryResultVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;

import java.util.function.Consumer;

public interface InfrastructureConnectionService {

    /**
     * 按 connectionId 点查单行（2026-11-27）：投影 uk(catalog_origin, connection_id) 直命中。
     * null = 不存在（不区分「已下线」与「从未存在」——由调用方文案决定）。
     */
    InfrastructureConnectionVO findById(String connectionId);

    InfrastructureConnectionListVO list(InfrastructureConnectionQuery query);

    /** 实例视图（2026-11-25）：同一份快照按 (productType, instanceId) 去重分组。 */
    InfrastructureConnectionInstanceListVO listInstances(InfrastructureConnectionInstanceQuery query);

    /**
     * 同 {@link #listInstances(InfrastructureConnectionInstanceQuery)}，但允许调用方
     * 追加**服务端下推**的命名空间/环境作用域（MCP per-key 作用域：下推不后滤）。
     * 追加的清单与 query 自身条件取交集，绝不放宽。
     */
    InfrastructureConnectionInstanceListVO listInstances(
            InfrastructureConnectionInstanceQuery query,
            java.util.List<String> scopeNamespaces,
            java.util.List<String> scopeEnvironments);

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

package io.github.dengmeiluan.infra.vo;

import lombok.Builder;
import lombok.Value;

/**
 * 服务配置中心的命名空间条目。
 *
 * <p>{@code scope} 是这一层最关键的字段：调用方必须能分辨「我拿到的是全集还是子集」。
 * {@code REGISTERED} = 只含登记过的；{@code ALL} = 自动发现的全集。
 *
 * <p>{@code configCount} 为该命名空间下可见配置文件的条数；计数不可得时为 {@code -1}
 * （不是 0——0 会被读成「没有配置」）。
 */
@Value
@Builder
public class InfrastructureConfigNamespaceVO {

    String namespaceId;
    String namespaceName;
    String environment;
    int configCount;
    /** REGISTERED | ALL */
    String scope;
}

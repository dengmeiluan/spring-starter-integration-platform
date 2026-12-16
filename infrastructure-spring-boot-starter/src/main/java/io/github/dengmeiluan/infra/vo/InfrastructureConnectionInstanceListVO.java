package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.time.Instant;
import java.util.List;

/**
 * 连接中心「实例视图」分页结果（2026-11-25）。
 *
 * <p>total 是**实例组数**（分页前），totalConnections 是筛选命中的**配置条目数**——
 * 两个数字回答两个不同问题，前端同时展示时必须各带主语（「N 个实例 / M 条连接」），
 * 不能合成一个「共 N 条」让用户猜是哪个粒度。</p>
 */
@Value
public class InfrastructureConnectionInstanceListVO {
    List<InfrastructureConnectionInstanceVO> instances;
    long total;
    long totalConnections;
    String snapshotVersion;
    boolean fromCache;
    Instant cacheExpiresAt;
    List<String> warnings;
    List<InfrastructureConnectionSourceStatusVO> sourceStatuses;
}

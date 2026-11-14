package io.github.dengmeiluan.infra.entity;

import lombok.Data;
import lombok.ToString;

import java.time.LocalDateTime;

@Data
public class InfrastructureConnectionSourceState {

    private Long id;
    @ToString.Exclude
    private String connectionSourceKey;
    @ToString.Exclude
    private String connectionId;
    private String environment;
    private String providerType;
    private String productType;
    @ToString.Exclude
    private String instanceName;
    @ToString.Exclude
    private String namespaceName;
    @ToString.Exclude
    private String configGroup;
    @ToString.Exclude
    private String dataId;
    private String status;
    private String reasonCode;
    private LocalDateTime lastAttemptAt;
    private LocalDateTime lastSuccessAt;
    private Long durationMillis;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

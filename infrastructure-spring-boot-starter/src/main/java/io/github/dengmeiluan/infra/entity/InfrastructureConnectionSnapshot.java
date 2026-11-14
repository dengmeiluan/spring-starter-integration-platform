package io.github.dengmeiluan.infra.entity;

import lombok.Data;
import lombok.ToString;

import java.time.LocalDateTime;

@Data
public class InfrastructureConnectionSnapshot {

    private Long id;
    private String snapshotVersion;
    private String status;
    private Integer recordCount;
    @ToString.Exclude
    private String warningsJson;
    @ToString.Exclude
    private String optionsJson;
    private LocalDateTime lastAttemptAt;
    private LocalDateTime lastSuccessAt;
    private LocalDateTime publishedAt;
    private LocalDateTime supersededAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
